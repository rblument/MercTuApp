/*
 * MERC^T: Multiple External Representations of Computation Tutor
 *
 *  (C) Richard Blumenthal, All rights reserved
 *
 *  Unauthorized use, duplication or distribution without the authors'
 *  permission is strictly prohibited.
 *
 *  Unless required by applicable law or agreed to in writing, this
 *  software is distributed on an "AS IS" basis without warranties
 *  or conditions of any kind, either expressed or implied.
 */
package edu.regis.merc.svc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import edu.regis.merc.err.IllegalArgException;
import edu.regis.merc.err.NonRecoverableException;
import edu.regis.merc.err.ObjNotFoundException;
import edu.regis.merc.model.Account;
import edu.regis.merc.model.RecoveryRequest;
import edu.regis.merc.model.Assessment;
import edu.regis.merc.model.AssessmentLevel;
import edu.regis.merc.model.Course;
import edu.regis.merc.model.Hint;
import edu.regis.merc.model.KnowledgeComponent;
import edu.regis.merc.model.PendingStep;
import edu.regis.merc.model.PendingTask;
import edu.regis.merc.model.Problem;
import edu.regis.merc.model.RepresentationKind;
import edu.regis.merc.model.SignInRequest;
import edu.regis.merc.model.Step;
import edu.regis.merc.model.StepChoice;
import edu.regis.merc.model.Student;
import edu.regis.merc.model.StudentModel;
import edu.regis.merc.model.Task;
import edu.regis.merc.model.TutoringSession;
import edu.regis.merc.model.Unit;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.GregorianCalendar;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The MERC tutor.
 *
 * @author rickb
 */
public class MercTutor implements TutorSvc {
    /**
     * The id of the default course taught by this tutor.
     */
    private static final int DEFAULT_COURSE_ID = 0;

    /**
     * The reply to a wrong answer that has no feedback of its own.
     */
    private static final String TRY_AGAIN = "Not quite. Please try again or request a hint.";

    /**
     * Follows a wrong choice's own feedback.
     */
    private static final String TRY_AGAIN_SHORT = "Please try again or request a hint.";

    /**
     * Handler for logging non-exception messages from this class versus thrown
     * exception, which are logged by the exception.
     */
    private static final Logger LOGGER = Logger.getLogger(MercTutor.class.getName());
    private static final TokenValidationCache TOKEN_CACHE = new TokenValidationCache(
            TokenValidationCache.MAX_ENTRIES, TokenValidationCache.RETENTION, System::nanoTime);

    /**
     * The current tutoring session, which contains information on the current
     * Student, StudentModel, Course, Task, Step, etc.
     */
    private TutoringSession session;

    private Student student;

    private StudentModel studentModel;

    /**
     * Convenience reference to the current gson object.
     */
    private Gson gson;

    // private Objective currObjective;

    /**
     * Initialize the tutor singleton (a NoOp).
     */
    public MercTutor() {
        this(null, null, null, TOKEN_CACHE);
    }

    private final SessionSvc sessions;
    private final AccountSvc accounts;
    private final StudentModelSvc studentModels;
    private final TokenValidationCache tokenCache;

    // Use the real session lifecycle with small test doubles for persistence and authentication.
    MercTutor(SessionSvc sessions, AccountSvc accounts, StudentModelSvc studentModels) {
        this(sessions, accounts, studentModels, new TokenValidationCache(
                TokenValidationCache.MAX_ENTRIES, TokenValidationCache.RETENTION, System::nanoTime));
    }

    MercTutor(SessionSvc sessions, AccountSvc accounts, StudentModelSvc studentModels,
            TokenValidationCache tokenCache) {
        this.sessions = sessions;
        this.accounts = accounts;
        this.studentModels = studentModels;
        this.tokenCache = tokenCache;
        gson = new GsonBuilder().setPrettyPrinting().create();
    }

    private SessionSvc sessionSvc() { return sessions == null ? ServiceFactory.findSessionSvc() : sessions; }
    private AccountSvc accountSvc() { return accounts == null ? ServiceFactory.findAccountSvc() : accounts; }
    private StudentModelSvc studentModelSvc() { return studentModels == null ? ServiceFactory.findStudentModelSvc() : studentModels; }

    private void rotateToken(TutoringSession saved) throws ObjNotFoundException, NonRecoverableException {
        String token = SecurityTokens.generate();
        String userId = saved.getStudent().getAccount().getUserId();
        sessionSvc().replaceSecurityToken(userId, token);
        tokenCache.invalidate(userId);
        saved.setSecurityToken(token);
    }

    private TutorReply logout(ClientRequest request) {
        try {
            boolean revoked = sessionSvc().revokeSecurityToken(request.getUserId(), request.getSecurityToken());
            if (revoked) tokenCache.invalidate(request.getUserId());
            return new TutorReply(revoked ? "LoggedOut" : "InvalidToken");
        } catch (NonRecoverableException ex) {
            // Never include SQL diagnostics or token-bearing request data in replies/logs.
            LOGGER.warning("Session logout could not be completed.");
            return new TutorReply(":ERR", "Unable to log out. Please try again.");
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public TutorReply request(ClientRequest request) {
        Logger.getLogger(MercTutor.class.getName()).log(Level.INFO, request.getRequestType().getRequestName());
        // Logout authenticates and revokes in one conditional DB operation; no progress load is needed.
        if (request.getRequestType() == ServerRequestType.LOGOUT) {
            if (request.getUserId() == null || request.getUserId().isBlank()
                    || request.getSecurityToken() == null || request.getSecurityToken().isBlank()) {
                return new TutorReply("InvalidToken");
            }
            return logout(request);
        }
        if (request.getRequestType() == ServerRequestType.RESET_PASSWORD) {
            return resetPassword(request);
        }
        // Uses reflection to invoke a method derived from the request name in
        // the client request (e.g., ":SignIn" invokes "signIn(...)").

        // Efficiently produce "signIn" from ":SignIn", for example.
        char[] c = request.getRequestType().getRequestName().toCharArray();
        c[1] = Character.toLowerCase(c[1]);

        char[] m = new char[c.length - 1];
        for (int i = 1; i < c.length; i++) {
            m[i - 1] = c[i];
        }

        String methodName = new String(m);

        // Most methods require verifying the given security token with the
        // one current known in the DB for the given user.
        switch (methodName) {
            case "completedStep":
                // case "getTask":
            case "newExample":
            case "requestHint":
            case "requestModel":
                String userId = request.getUserId();
                TutorReply rejected = authenticateTutoringRequest(userId, request.getSecurityToken());
                if (rejected != null) return rejected;

                String msg = "Session verified for " + request.getUserId();
                Logger.getLogger(MercTutor.class.getName()).log(Level.INFO, msg);
                break;

            default: // e.g., signIn itself, newAccount
                Logger.getLogger(MercTutor.class.getName()).log(Level.INFO, "No token verification required");
        }

        // Security token has been verified or not required (e.g., signIn,
        // createAccount).
        if (request.getRequestType() == ServerRequestType.MODEL_REQUEST
                || request.getRequestType() == ServerRequestType.COMPLETED_STEP) {
            try {
                return request.getRequestType() == ServerRequestType.MODEL_REQUEST
                        ? requestModel(request.getData(), request.getSecurityToken())
                        : completedStep(request.getData(), request.getSecurityToken());
            } catch (JsonParseException ex) {
                return new TutorReply(":ERR", "Invalid tutoring step or answer data.");
            } catch (RuntimeException ex) {
                return createError("ShaTuTutor_ERR_5", ConnectionDiagnostics.safeCause(ex));
            }
        }
        try {
            Method method = getClass().getMethod(methodName, String.class);

            return (TutorReply) method.invoke(this, request.getData());

        } catch (NoSuchMethodException ex) {
            return createError("Tutor received an unknown request type: " + request.getRequestType().getRequestName(),
                    ex);
        } catch (SecurityException ex) {
            return createError("ShaTuTutor_ERR_2", ex);
        } catch (IllegalAccessException ex) {
            return createError("ShaTuTutor_ERR_3", ex);
        } catch (IllegalArgumentException ex) {
            return createError("ShaTuTutor_ERR_4", ex);
        } catch (InvocationTargetException ex) {
            return createError("ShaTuTutor_ERR_5", (Exception) ex.getCause());
        }
    }

    /**
     * Creates a new student account
     *
     * This method handles ":CreateAccount" requests from the GUI client.
     *
     * @param jsonAcct a JSon encoded Account object
     * @throws NonRecoverableException perhaps see getCause().getErrorCode().
     * @return a TutorReply if successful the status is "Created", otherwise the
     *         status is ":ERR".
     */
    public TutorReply createAccount(String jsonAcct) throws NonRecoverableException {
        Account acct = gson.fromJson(jsonAcct, Account.class);

        if (acct.getPassword() == null || acct.getPassword().isEmpty()) {
            return createError("A password is required to create an account.", null);
        }

        int courseId = DEFAULT_COURSE_ID; // Currently only one course

        try {
            ServiceFactory.findAccountSvc().create(acct);
            acct.setPassword("");
        } catch (IllegalArgException e) {
            return createError(String.format("Account %s exists", acct.getUserId()), null);
        }

        try {
            Course course = ServiceFactory.findCourseSvc().retrieve(courseId);

            student = createStudent(acct, course);

            createSession(student, course);

            return new TutorReply("Created");

        } catch (ObjNotFoundException ex) {
            return createError("Unknown course: " + courseId, null);
        }
    }

    /**
     * Verifies the user is in the database and the security question and answer
     * match.
     *
     * This method handles ":VerifyUser" requests from the GUI client.
     *
     * @param jsonAcct a JSon encoded Account object
     * @return a TutorReply if successful the status is "Created", otherwise the
     *         status is ":ERR".
     * @throws edu.regis.merc.err.NonRecoverableException
     */
    public TutorReply verifyUser(String jsonAcct) throws NonRecoverableException {
        RecoveryRequest request = gson.fromJson(jsonAcct, RecoveryRequest.class);
        RecoverySvc recovery = new RecoverySvc(userId -> accountSvc().retrieve(userId));
        try {
            Account dbAcct = recovery.verifyAnswer(request);

            if (dbAcct != null) {

                student = new Student(dbAcct);

                try {
                    StudentModelSvc stuModSvc = studentModelSvc();
                    studentModel = stuModSvc.retrieve(dbAcct.getUserId());
                    student.setStudentModel(studentModel);
                } catch (ObjNotFoundException e) {
                    student = createStudent(dbAcct, ServiceFactory.findCourseSvc().retrieve(DEFAULT_COURSE_ID));
                }

                dbAcct.setPassword("");
                // Check if session already exists before creating
                SessionSvc sessionSvc = sessionSvc();
                TutoringSession session;

                try {
                    session = sessionSvc.retrieve(dbAcct.getUserId()); // already exists
                } catch (ObjNotFoundException e) {
                    // session does not exist, create it
                    session = createSession(student, ServiceFactory.findCourseSvc().retrieve(DEFAULT_COURSE_ID));
                }

                rotateToken(session);
                TutorReply reply = new TutorReply("Verified");
                reply.setData("\"" + session.getSecurityToken() + "\"");
                return reply;

            } else {
                return new TutorReply("InvalidAnswer");
            }

        } catch (ObjNotFoundException e) {
            return new TutorReply("InvalidAnswer");
        } catch (NonRecoverableException ex) {
            LOGGER.log(Level.SEVERE, null, ex);
            return new TutorReply();
        }
    }

    /** Public lookup returns only the stored question, never an account or token. */
    public TutorReply getSecurityQuestion(String json) {
        RecoveryRequest request = gson.fromJson(json, RecoveryRequest.class);
        RecoverySvc recovery = new RecoverySvc(userId -> accountSvc().retrieve(userId));
        return recovery.questionFor(request == null ? null : request.getUserId());
    }

    /**
     * Resets password for user currently in database
     *
     * This method handles ":ResetPassword" requests from the GUI client.
     *
     * @param request the password-reset request and its session token
     * @return a reply indicating whether the password was reset
     */
    private TutorReply resetPassword(ClientRequest request) {
        String userId = request.getUserId();
        String token = request.getSecurityToken();
        if (userId == null || userId.isBlank() || token == null || token.isBlank()) {
            return new TutorReply(":ERR", "Illegal Security Token");
        }

        try {
            Account acct = gson.fromJson(request.getData(), Account.class);
            if (acct == null || acct.getPassword() == null || acct.getPassword().isEmpty()) {
                return new TutorReply(":ERR", "A password is required to reset the password on an account.");
            }
            if (!userId.equals(acct.getUserId())) {
                return new TutorReply("IllegalUserId");
            }
            if (!accountSvc().resetPassword(userId, token, acct.getPassword())) {
                return new TutorReply(":ERR", "Illegal Security Token");
            }
            tokenCache.invalidate(userId);
            return new TutorReply("PasswordReset");
        } catch (com.google.gson.JsonParseException ex) {
            return new TutorReply(":ERR", "Invalid password reset request.");
        } catch (NonRecoverableException ex) {
            LOGGER.warning("Password reset could not be completed.");
            return new TutorReply(":ERR", "Unable to reset password. Please try again.");
        }
    }

    /**
     * Attempts to sign a student in.
     *
     * This method handles ":SignIn" requests from the GUI client.
     *
     * @param jsonUser a JSon encoded User object
     * @return a TutorReply, if successful, the status is "Authenticated" with
     *         data being a JSon encoded TutoringSession object.
     */
    public TutorReply signIn(String jsonUser) {
        SignInRequest request = gson.fromJson(jsonUser, SignInRequest.class);

        try {
            if (request.getUserId() == null || request.getUserId().isEmpty() || request.getPassword() == null || request.getPassword().isEmpty()) {
                return new TutorReply("InvalidPassword");
            }
            AccountSvc acctSvc = accountSvc();
            Optional<Account> optAcct = acctSvc.validatePassword(request.getUserId(), request.getPassword());
            if(optAcct.isPresent()) {
                Account dbAcct = optAcct.get();
                student = new Student(dbAcct);

                try {
                    StudentModelSvc stuModSvc = studentModelSvc();
                    studentModel = stuModSvc.retrieve(dbAcct.getUserId());
                    student.setStudentModel(studentModel);

                } catch (ObjNotFoundException ex) {
                    TutorReply reply = new TutorReply(":ERR");
                    reply.setData("Student model not found in sign in for: " + dbAcct.getUserId());
                    return reply;
                }

                SessionSvc svc = sessionSvc();
                TutoringSession session = svc.retrieve(student.getAccount().getUserId());

                Step step = session.currentTask().currentStep().getStep();
                // switch (step.getSubType()) {
                // case DISPLAY_ALL:
                // step.getData();
                // brek;
                // case TM_DESCRIPTION:
                // TMDescription tmdescrp = gson.fromJson(step.getData(), TMDescription.class);
                // tmdescrp.getTmId();
                // }
                // ToDo: tmp remove
                // TuringMachine tm = createTestModel();
                // TuringMachine tm = session.get
                // Problem problem = new Problem();
                // problem.setTuringMachine(tm);
                // session.currentTask().getTask().setProblem(problem);

                rotateToken(session);
                TutorReply reply = new TutorReply("Authenticated");

                reply.setData(gson.toJson(session));

                return reply;

            } else {
                return new TutorReply("InvalidPassword");
            }

        } catch (ObjNotFoundException e) {
            return new TutorReply("UnknownUser");
        } catch (NonRecoverableException ex) {
            Logger.getLogger(MercTutor.class
                    .getName()).log(Level.SEVERE, null, ex);
            return new TutorReply();
        }
    }
    // ToDo: Temporary
    /*
     * public TuringMachine createTestModel() {
     * TuringMachine tm = new TuringMachine();
     *
     * ArrayList<State> states = new ArrayList<>();
     *
     * State state = new State("Q0");
     *
     * GuiCtx ctx = new GuiCtx();
     * ctx.setX(100);
     * ctx.setY(100);
     * ctx.setWidth(30);
     * ctx.setHeight(30);
     *
     * state.setGuiCtx(ctx);
     *
     * states.add(state);
     *
     * tm.setStates(states);
     *
     * return tm;
     * }
     */

    /**
     * Returns a hint to the GUI client, if any
     *
     * This method handles ":RequestHint" requests from the GUI client.
     *
     * @param jsonObj
     * @return a TutorReply, if successful, the status is "Hint" with data being
     *         a displayable hint text string.
     */
    public TutorReply requestHint(String jsonObj) {
        System.out.println("--- Server Received Hint Request ---");

        // unpack the json to find out which step the student is on
        StudentPayload payload = gson.fromJson(jsonObj,
                StudentPayload.class);
        int activeStepId = payload.getStepId();
        int requestedHintIndex = payload.getHintIndex();

        System.out.println("Client requested hint index " + requestedHintIndex + " for Step ID: " + activeStepId);
        System.out.println("Student requested a hint for Step ID: " + activeStepId);

        // find the step the client is asking about
        Step requestedStep = null;
        if (session != null && session.currentTask() != null) {
            for (Step s : session.currentTask().getTask().getSteps()) {
                if (s.getId() == activeStepId) {
                    requestedStep = s;
                    break;
                }
            }
        }

        if (requestedStep == null) {
            return new TutorReply(":ERR", "Step not found in current task.");
        }

        // grab the hints for this step
        ArrayList<Hint> hints = requestedStep.getHints();
        if (hints == null || hints.isEmpty()) {
            return new TutorReply("Hint", "Sorry, no hints available for this step.");
        }

        // ensure the index is safe
        if (requestedHintIndex >= hints.size()) {
            requestedHintIndex = 0;
        }

        // send the hint back
        String hintText = hints.get(requestedHintIndex).getText();
        System.out.println("Sending Hint: " + hintText);

        return new TutorReply("Hint", hintText);
    }

    /** Reveal the current answer and advance without grading a response. */
    private TutorReply requestModel(String jsonObj, String presentedToken) {
        StudentPayload payload = gson.fromJson(jsonObj, StudentPayload.class);
        PendingStep current = currentPendingStep();
        if (payload == null || current == null || current.getStep() == null || current.isCompleted()
                || payload.getPendingStepId() <= 0 || current.getId() != payload.getPendingStepId()
                || current.getStep().getId() != payload.getStepId()) {
            return new TutorReply(":ERR", "The requested step is no longer current or is already finished. Sign in again to resume.");
        }
        Integer answer = answerToReveal(current.getStep());
        if (answer == null) {
            return new TutorReply(":ERR", "This step does not have answer data configured.");
        }

        TutorReply reply = advanceProgress(current, presentedToken);
        if (!":ERR".equals(reply.getStatus())) {
            reply.setRevealedAnswerId(answer);
        }
        return reply;
    }

    /**
     * Return the id that Show Answer reveals for the given step: the correct
     * choice on a multiple choice step, otherwise (a selection step) the
     * component the step expects, exactly as before multiple choice existed.
     *
     * @param step the step being revealed
     * @return the answer's id, or null if the step has no answer configured
     */
    private Integer answerToReveal(Step step) {
        if (step.isMultipleChoice()) {
            StepChoice correct = step.correctChoice();
            return correct == null ? null : correct.getId();
        }

        StepData answer = gson.fromJson(step.getData(), StepData.class);
        return answer == null ? null : answer.correctComponentId;
    }

    private PendingStep currentPendingStep() {
        PendingTask task = session == null ? null : session.currentTask();
        return task == null ? null : task.currentStep();
    }

    private TutorReply completedStep(String jsonObj, String presentedToken) {
        System.out.println("--- Server Received Completed Step ---");

        // parse the JSON into the helper object
        StudentPayload payload = gson.fromJson(jsonObj, StudentPayload.class);
        if (payload == null) return new TutorReply(":ERR", "Missing tutoring step.");
        int studentAnswerId = payload.getSelectedComponentId();
        int activeStepId = payload.getStepId();

        System.out.println("Client is grading Step ID: " + activeStepId);
        System.out.println("Student clicked ID: " + studentAnswerId);

        // The session's own pointer decides which step is being answered, not
        // the id the client sent. Grading one step while advancing another is
        // how a correct answer could leave the student on the same question.
        PendingStep pendingStep = currentPendingStep();

        // getStep() is null when a PendingStep row names a StepId the task does
        // not contain, which findStepById reports by returning null rather than
        // failing.
        Step currentStep = pendingStep == null ? null : pendingStep.getStep();

        if (currentStep == null) {
            return new TutorReply(":ERR", "No current step in this session.");
        }

        if (currentStep.getId() != activeStepId || pendingStep.isCompleted()) {
            // A stale client, or one that advanced on its own. Answering a
            // step the session has already moved past must not count.
            System.out.println("Rejected: session is on step " + currentStep.getId()
                    + ", client submitted step " + activeStepId);

            return new TutorReply(":ERR", "Step " + activeStepId + " is not the current step.");
        }

        // Multiple choice steps are graded against their choices; every
        // other step is a selection step and is graded below as it always was.
        if (currentStep.isMultipleChoice()) {
            return completedChoiceStep(pendingStep, payload, presentedToken);
        }

        if (currentStep.getData() == null || currentStep.getData().isEmpty()) {
            return new TutorReply(":ERR", "This step does not have grading data");
        }

        StepData expectedData = gson.fromJson(currentStep.getData(), StepData.class);

        if (expectedData == null || expectedData.correctComponentId == null) {
            return new TutorReply(":ERR", "This step does not have grading data");
        }
        if (expectedData.representation == null) {
            // Grading on the component id alone would accept the same id from
            // any representation, which is how a lambda question could be
            // answered by clicking the mu-recursive function.
            return new TutorReply(":ERR",
                    "Step " + activeStepId + " does not say which representation it expects.");
        }

        System.out.println("--- Grading Logic ---");
        System.out.println("Student answered " + payload.getRepresentation()
                + " component " + studentAnswerId);
        System.out.println("Step expects   " + expectedData.representation
                + " component " + expectedData.correctComponentId);

        if (!isCorrect(expectedData, payload)) {
            return new TutorReply("Incorrect", TRY_AGAIN);
        }
        return advanceProgress(pendingStep, presentedToken);
    }

    /**
     * Grade the answer to a multiple choice step, which the caller has
     * already confirmed is the session's current, unfinished step.
     *
     * A wrong choice that carries feedback gets that feedback, so the student
     * hears why that answer is wrong rather than only that it is.
     *
     * @param pendingStep the session's current step
     * @param payload the answer the client sent
     * @param presentedToken the token the request was authenticated with
     * @return Incorrect, an advance status, or ":ERR"
     */
    private TutorReply completedChoiceStep(PendingStep pendingStep, StudentPayload payload, String presentedToken) {
        Step step = pendingStep.getStep();

        if (step.correctChoice() == null) {
            return new TutorReply(":ERR", "This step does not have grading data");
        }
        if (payload.getSelectedChoiceId() == null) {
            return new TutorReply(":ERR", "Choose one of the answers before submitting.");
        }

        if (!isCorrectChoice(step, payload)) {
            StepChoice chosen = step.findChoiceById(payload.getSelectedChoiceId());
            String feedback = chosen == null ? null : chosen.getFeedback();

            return new TutorReply("Incorrect",
                    feedback == null || feedback.isBlank() ? TRY_AGAIN : feedback + "\n\n" + TRY_AGAIN_SHORT);
        }
        return advanceProgress(pendingStep, presentedToken);
    }

    /**
     * Decide whether a submitted choice answers a multiple choice step.
     *
     * A choice id the step does not offer is wrong rather than an error, the
     * same way a component id the step does not expect is.
     *
     * @param step the multiple choice step, as loaded on the server
     * @param submitted the answer the client sent
     * @return true if the student picked a correct choice
     */
    static boolean isCorrectChoice(Step step, StudentPayload submitted) {
        if (step == null || submitted == null || submitted.getSelectedChoiceId() == null) {
            return false;
        }

        StepChoice chosen = step.findChoiceById(submitted.getSelectedChoiceId());
        return chosen != null && chosen.isCorrect();
    }

    private TutorReply advanceProgress(PendingStep finished, String presentedToken) {
        PendingTask task = session.currentTask();
        finished.setIsCompleted(true);
        try {
            String status = task.advanceStep() ? "Success" : advanceTask(session, task);
            if (!sessionSvc().saveProgress(session, finished, presentedToken, session.currentTask() != task)) {
                return new TutorReply(":ERR", "The session or current step has changed. Sign in again to resume.");
            }
            return new TutorReply(status, gson.toJson(session));
        } catch (NonRecoverableException ex) {
            return createError("Unable to save tutoring progress.", ex);
        }
    }

    /**
     * Move the given session off a task whose steps are all complete.
     *
     * Tries the next task in the current problem, then the first task of the
     * next problem in the unit.
     *
     * @param session the session whose current task is finished
     * @param finished the pending task that was just completed
     * @return the transition status
     */
    private String advanceTask(TutoringSession session, PendingTask finished) throws NonRecoverableException {
        Problem problem = session.getProblem();
        int nextTaskSequence = finished.getTask().getSequenceIndex() + 1;

        Task nextTask = problem.findTaskBySequence(nextTaskSequence);

        if (nextTask != null) {
            return startTask(session, problem, nextTask, "TaskComplete");
        }

        // The problem is finished too, so look for the next one in the unit.
        int unitId = session.getUnit().getId();
        int nextProblemSequence = problem.getSequenceIndex() + 1;

        Optional<Problem> nextProblem = ServiceFactory.findProbelmSvc()
                .retrieveByUnitAndSequence(unitId, nextProblemSequence);

        if (nextProblem.isEmpty()) {
            System.out.println("Unit complete! No problem at sequence " + nextProblemSequence);

            return "UnitComplete";
        }

        Problem advanced = nextProblem.get();
        Task firstTask = advanced.findTaskBySequence(0);

        if (firstTask == null) {
            throw new NonRecoverableException("Problem " + advanced.getId() + " has no task at sequence 0.");
        }

        return startTask(session, advanced, firstTask, "ProblemComplete");
    }

    /**
     * Prepare the next task for the same transaction that completes the outgoing step.
     *
     * @param session the session to move
     * @param problem the problem the task belongs to
     * @param task the task to start
     * @param status the reply status to return on success
     * @return the transition status
     */
    private String startTask(TutoringSession session, Problem problem, Task task, String status)
            throws NonRecoverableException {
        if (task.getSteps().isEmpty()) {
            throw new NonRecoverableException("Task " + task.getId() + " has no first step.");
        }
        session.setProblem(problem);

        // The task list holds outstanding tasks, so the finished one is
        // replaced rather than added to.
        PendingTask pendingTask = new PendingTask(task);
        pendingTask.setCurrentStep(new PendingStep(task.getCurrentStep()));

        ArrayList<PendingTask> tasks = new ArrayList<>();
        tasks.add(pendingTask);
        session.setTasks(tasks);

        return status;
    }

    /**
     * Handles :NewExample requests from the client.
     *
     * @param json a JSon String encoding a NewExampleRequest object
     * @return TutorReply
     */
    public TutorReply newExample(String json) {
        System.out.println("nexExample()");

        return null;
    }

    /**
     * Create and save a new tutoring session associated with the given account.
     *
     * @param student the student user
     * @throws NonRecoverableException
     * @return the new TutoringSession
     */
    private TutoringSession createSession(Student student, Course course) throws NonRecoverableException {
        Account account = student.getAccount();

        TutoringSession tSession = new TutoringSession(student);
        tSession.setStartDate(new GregorianCalendar());
        tSession.setCourse(course.getDigest());

        Unit unit = course.findUnitBySequenceId(0); // The first unit
        tSession.setUnit(unit.getDigest());

        Problem problem = unit.findProblemBySequence(0); // First Problem
        tSession.setProblem(problem);

        Task task = problem.findTaskBySequence(0); // Task task = getFirstTask(course);
        PendingTask pendingTask = new PendingTask(task);
        pendingTask.setCurrentStep(new PendingStep(task.getCurrentStep()));
        tSession.addTask(pendingTask);

        // Initial account creation still creates progress once; sign-in rotates only the token.
        tSession.setSecurityToken(SecurityTokens.generate());

        try {
            ServiceFactory.findSessionSvc().create(tSession);

            return tSession;

        } catch (IllegalArgException ex) {
            throw new NonRecoverableException("Session already exists", ex);
        }
    }

    /**
     * Create a Student for the given Account and save their initial student
     * model to the database.
     *
     * @param account   an Account representing a new student user
     * @param course a Course that will be tutored to the student
     * @return a Student whose StudentModel reflects the specified course
     * @throws NonRecoverableException perhaps see getCause().getErrorCode().
     */
    private Student createStudent(Account account, Course course)
            throws NonRecoverableException {

        student = new Student(account);
        studentModel = student.getStudentModel();

        for (KnowledgeComponent outcome : course.getOutcomes()) {
            Assessment assessment = new Assessment(outcome, AssessmentLevel.NOT_STARTED);

            studentModel.addAssessment(outcome.getId(), assessment);
        }

        StudentModelSvc stuSvc = ServiceFactory.findStudentModelSvc();

        stuSvc.create(student);

        return student;

    }

    /** Load the authorized session and student, or return the tutor error to send. */
    private TutorReply authenticateTutoringRequest(String userId, String token) {
        if (userId == null || userId.isBlank() || token == null || token.isBlank()) {
            return new TutorReply(":ERR", "Illegal Security Token");
        }

        SessionSvc service = sessionSvc();
        long revision = tokenCache.revision();
        String fingerprint = SecurityTokens.fingerprint(token);
        boolean cached = tokenCache.contains(userId, fingerprint);
        try {
            if (!cached && !SecurityTokens.matches(service.retrieveSecurityToken(userId), token)) {
                return new TutorReply(":ERR", "Illegal Security Token");
            }

            // Protected requests already need the session. Its DB token is authoritative
            // on both paths, including when another process revokes or rotates a token.
            TutoringSession loaded = service.retrieve(userId);
            if (!SecurityTokens.matches(loaded.getSecurityToken(), token)) {
                if (cached) tokenCache.invalidate(userId);
                return new TutorReply(":ERR", "Illegal Security Token");
            }

            student = new Student(accountSvc().retrieve(userId));
            try {
                studentModel = studentModelSvc().retrieve(userId);
                student.setStudentModel(studentModel);
            } catch (ObjNotFoundException ex) {
                return new TutorReply(":ERR", "Student model not found for: " + userId);
            }

            session = loaded;
            if (!cached) tokenCache.remember(userId, fingerprint, revision);
            return null;
        } catch (ObjNotFoundException ex) {
            return createError("No session exists for user: " + userId, ex);
        } catch (NonRecoverableException ex) {
            return createError(ex.toString(), ex);
        }
    }

    /**
     * Return the first task that should be performed in the given course.
     *
     * @param course
     * @return a Task that should be completed first.
     * @throws NonRecoverableException see the message text.
     */
    /*
     * private Task getFirstTask(Course course) throws NonRecoverableException {
     * System.out.println("Tutor: primary: " + course.getPrimaryPedagogy());
     * switch (course.getPrimaryPedagogy()) {
     * case STUDENT_CHOICE:
     * return null; // ToDo
     *
     * case FIXED_SEQUENCE:
     * Unit unit = course.findUnitBySequenceId(0);
     *
     * if (unit == null) {
     * throw new NonRecoverableException("Unit 0 not found in course: " +
     * course.getId());
     * }
     *
     * Task task = unit.findTaskBySequence(0);
     *
     * if (task == null) {
     * throw new NonRecoverableException("Task 0 not found in Unit 0 of course: " +
     * course.getId());
     * }
     *
     * return task;
     *
     * case MASTERY_LEARNING:
     * return null; // ToDo
     *
     * case MICROADAPTATION:
     * return null; // ToDo
     *
     * default:
     * throw new NonRecoverableException("Unknwon task selection in course: " +
     * course.getId());
     * }
     * }
     */

    /**
     * Utility for logging an error and an creating a tutoring reply error with
     * the given message, and optional originating exception.
     *
     * @param errMsg a displayable error message
     * @param ex     the original exception, if any, that caused the error,
     *               otherwise null.
     * @return a TutorReply with an ":ERR" status
     */
    public TutorReply createError(String errMsg, Throwable ex) {
        if (ex == null) {
            Logger.getLogger(MercTutor.class.getName()).log(Level.SEVERE, errMsg);
        } else {
            Logger.getLogger(MercTutor.class.getName()).log(Level.SEVERE, errMsg, ex);
        }

        return new TutorReply(":ERR", errMsg);
    }

    /**
     * Decide whether a submitted answer matches what a step expects.
     *
     * A component id is only unique within one representation, so both the
     * representation and the id have to agree. Checking the id alone let a
     * student answer a lambda calculus question by clicking the mu-recursive
     * function, because the lambda variable "s" and the mu parameter "x"
     * were both numbered 101.
     *
     * A step whose data names no representation is treated as unanswerable
     * rather than as matching anything: an answer accepted on the id alone is
     * the defect this guards against.
     *
     * @param expected the step's grading data, parsed from Step.Data
     * @param submitted the answer the client sent
     * @return true if the answer is correct
     */
    static boolean isCorrect(StepData expected, StudentPayload submitted) {
        if (expected == null || submitted == null) {
            return false;
        }

        if (expected.representation == null || submitted.getRepresentation() == null) {
            return false;
        }

        return expected.correctComponentId != null && expected.representation == submitted.getRepresentation()
                && expected.correctComponentId == submitted.getSelectedComponentId();
    }

    /**
     * A step's grading data, parsed from the Step.Data column.
     *
     * Unlike StudentPayload this is not part of the client protocol. it's
     * read from the database and never leaves the server so it stays here
     * with the only code that uses it.
     */
    static class StepData {
        RepresentationKind representation;
        Integer correctComponentId;
    }
}

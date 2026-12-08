package edu.regis.merc.svc;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import edu.regis.merc.err.NonRecoverableException;
import edu.regis.merc.model.*;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LogoutSessionTest {
    private static final String EMAIL = "student@example.com";
    private final Gson gson = new Gson();

    private final class Fixture {
        private final Account account = new Account(EMAIL);
        private final TutoringSession saved = new TutoringSession(new Student(account));
        private String stored = SecurityTokens.generate();
        private boolean failDatabase;
        private boolean failSessionLoad;
        private boolean failPasswordReset;
        private int passwordResets;
        private int progressWrites;
        private int rotations;
        private int nextPendingStepId = 301;
        private int tokenLookups;
        private int sessionLoads;
        private final AtomicLong time = new AtomicLong();
        private final TokenValidationCache cache = new TokenValidationCache(2, Duration.ofSeconds(10), time::get);
        private final MercTutor tutor;

        private Fixture() {
            this(3, 2);
        }

        private Fixture(int maxIncorrectAttempts, int maxHints) {
            account.setSecurityAnswer("existing-answer-hash");
            account.setSecurityQuestion(0);
            saved.setId(42);
            saved.setSecurityToken(stored);
            Task task = new Task(70);
            Step step = new Step(120);
            task.addStep(step);
            PendingTask pending = new PendingTask(task);
            PendingStep current = new PendingStep(300, step);
            current.setCurrentHintIndex(2);
            pending.setCurrentStep(current);
            saved.addTask(pending);
            SessionSvc sessions = proxy(SessionSvc.class, (name, args) -> {
                if (failDatabase) throw new NonRecoverableException("Test database unavailable");
                switch (name) {
                    case "saveProgress":
                        progressWrites++;
                        PendingStep next = saved.currentTask().currentStep();
                        if (next.getId() == Model.DEFAULT_ID) next.setId(nextPendingStepId++);
                        return SessionSvc.SubmissionSave.SAVED;
                    case "retrieve":
                        sessionLoads++;
                        if (failSessionLoad) throw new NonRecoverableException("Test session load failed");
                        saved.setSecurityToken(stored);
                        return saved;
                    case "retrieveSecurityToken": tokenLookups++; return stored;
                    case "consumeStepAllowance":
                        PendingStep stepToCount = (PendingStep) args[1];
                        assertEquals(stored, args[2]);
                        boolean hint = args[3] == SessionSvc.StepCounter.HINTS;
                        int used = hint ? stepToCount.getCurrentHintIndex() : stepToCount.getIncorrectAttempts();
                        if (used >= (int) args[4]) return new SessionSvc.StepUsage(used, false);
                        if (hint) stepToCount.setCurrentHintIndex(used + 1);
                        else stepToCount.setIncorrectAttempts(used + 1);
                        return new SessionSvc.StepUsage(used + 1, true);
                    case "replaceSecurityToken": stored = (String) args[1]; rotations++; return null;
                    case "revokeSecurityToken":
                        if (!SecurityTokens.matches(stored, (String) args[1])) return false;
                        stored = "";
                        return true;
                    default: throw new AssertionError("Unexpected persistence operation: " + name);
                }
            });
            AccountSvc accounts = proxy(AccountSvc.class, (name, args) -> {
                switch (name) {
                    case "validatePassword": return "correct-password".equals(args[1]) ? Optional.of(account) : Optional.empty();
                    case "exists": return SessionSvc.SubmissionSave.SAVED;
                    case "retrieve": return account;
                    case "resetPassword":
                        if (failPasswordReset) throw new NonRecoverableException("Test database unavailable");
                        if (!SecurityTokens.matches(stored, (String) args[1])) return false;
                        account.setPassword((String) args[2]);
                        stored = "";
                        passwordResets++;
                        return true;
                    default: throw new AssertionError("Unexpected account operation: " + name);
                }
            });
            StudentModelSvc models = proxy(StudentModelSvc.class, (name, args) -> {
                if (name.equals("retrieve")) return new StudentModel(EMAIL);
                throw new AssertionError("Unexpected model operation: " + name);
            });
            tutor = new MercTutor(sessions, accounts, models, maxIncorrectAttempts, maxHints, cache);
        }

        private TutorReply logout(String token) {
            ClientRequest request = new ClientRequest(ServerRequestType.LOGOUT);
            request.setUserId(EMAIL);
            request.setSecurityToken(token);
            return tutor.request(request);
        }

        private TutorReply login() {
            return tutor.signIn("{\"userId\":\"" + EMAIL + "\",\"password\":\"correct-password\"}");
        }

        private TutorReply hint(String token) {
            ClientRequest request = new ClientRequest(ServerRequestType.REQUEST_HINT);
            request.setUserId(EMAIL);
            request.setSecurityToken(token);
            StudentPayload payload = new StudentPayload(120);
            payload.setPendingStepId(saved.currentTask().currentStep().getId());
            request.setData(gson.toJson(payload));
            return tutor.request(request);
        }
    }

    @Test void warmRequestsSkipOnlyThePreliminaryReadAndExpirationRestoresIt() {
        Fixture f = new Fixture(3, 3);
        PendingStep step = f.saved.currentTask().currentStep();
        step.setCurrentHintIndex(0);
        addAuthoredHint(step, "First hint");
        addAuthoredHint(step, "Second hint");
        addAuthoredHint(step, "Third hint");
        assertEquals("Hint", f.hint(f.stored).getStatus());
        assertEquals("Hint", f.hint(f.stored).getStatus());
        assertEquals(1, f.tokenLookups);
        assertEquals(2, f.sessionLoads);
        f.time.set(Duration.ofSeconds(10).toNanos());
        assertEquals("Hint", f.hint(f.stored).getStatus());
        assertEquals(2, f.tokenLookups);
        assertEquals(3, f.sessionLoads);
    }

    @Test void invalidAndFailedChecksNeverWarmTheCache() {
        Fixture f = new Fixture(3, 3);
        PendingStep step = f.saved.currentTask().currentStep();
        step.setCurrentHintIndex(0);
        addAuthoredHint(step, "First hint");
        addAuthoredHint(step, "Second hint");
        addAuthoredHint(step, "Third hint");
        assertEquals(":ERR", f.hint("incorrect").getStatus());
        assertEquals(":ERR", f.hint("incorrect").getStatus());
        assertEquals(2, f.tokenLookups);
        assertEquals(0, f.sessionLoads);
        f.failSessionLoad = true;
        assertEquals(":ERR", f.hint(f.stored).getStatus());
        assertFalse(f.cache.contains(EMAIL, SecurityTokens.fingerprint(f.stored)));
        f.failSessionLoad = false;
        assertEquals("Hint", f.hint(f.stored).getStatus());
        assertEquals(4, f.tokenLookups);
        f.failDatabase = true;
        assertEquals(":ERR", f.hint(f.stored).getStatus(), "A warm cache must fail closed without the DB");
        assertEquals(4, f.tokenLookups);
    }

    @Test void warmCredentialsAreInvalidatedByLogoutAndRotation() {
        Fixture f = new Fixture(3, 3);
        PendingStep step = f.saved.currentTask().currentStep();
        step.setCurrentHintIndex(0);
        addAuthoredHint(step, "First hint");
        addAuthoredHint(step, "Second hint");
        addAuthoredHint(step, "Third hint");
        String first = f.stored;
        assertEquals("Hint", f.hint(first).getStatus());
        assertEquals("Authenticated", f.login().getStatus());
        assertFalse(f.cache.contains(EMAIL, SecurityTokens.fingerprint(first)));
        assertEquals(":ERR", f.hint(first).getStatus());
        String second = f.stored;
        assertEquals("Hint", f.hint(second).getStatus());
        assertEquals("LoggedOut", f.logout(second).getStatus());
        assertFalse(f.cache.contains(EMAIL, SecurityTokens.fingerprint(second)));
        assertEquals(":ERR", f.hint(second).getStatus());
    }

    @Test void noHintsAndShortAuthoredListsDoNotSpendAConfiguredAllowance() {
        Fixture f = new Fixture(3, 5);
        PendingStep step = f.saved.currentTask().currentStep();
        step.setCurrentHintIndex(0);
        ClientRequest hint = new ClientRequest(ServerRequestType.REQUEST_HINT);
        hint.setUserId(EMAIL);
        hint.setSecurityToken(f.stored);
        StudentPayload payload = new StudentPayload(step.getStep().getId());
        payload.setPendingStepId(step.getId());
        hint.setData(gson.toJson(payload));
        assertEquals("NoHints", f.tutor.request(hint).getStatus());
        assertEquals(0, step.getCurrentHintIndex());

        addAuthoredHint(step, null);
        addAuthoredHint(step, "");
        addAuthoredHint(step, " \t\n");
        assertEquals(0, restoredHintsRemaining(f));
        hint.setSecurityToken(f.stored);
        TutorReply unavailable = f.tutor.request(hint);
        assertEquals("NoHints", unavailable.getStatus());
        assertEquals(0, unavailable.getRemainingAllowance());
        assertEquals(0, step.getCurrentHintIndex());

        addAuthoredHint(step, "First usable hint");
        addAuthoredHint(step, "\t");
        addAuthoredHint(step, "Second usable hint");
        assertEquals(2, restoredHintsRemaining(f));
        hint.setSecurityToken(f.stored);
        TutorReply first = f.tutor.request(hint);
        assertEquals("Hint", first.getStatus());
        assertEquals("First usable hint", first.getData());
        assertEquals(1, first.getRemainingAllowance());
        assertEquals(1, restoredHintsRemaining(f));
        hint.setSecurityToken(f.stored);
        TutorReply second = f.tutor.request(hint);
        assertEquals("Hint", second.getStatus());
        assertEquals("Second usable hint", second.getData());
        assertEquals(0, second.getRemainingAllowance());
        assertEquals("NoneLeft", f.tutor.request(hint).getStatus());
        assertEquals(2, step.getCurrentHintIndex());
    }

    private void addAuthoredHint(PendingStep step, String text) {
        Hint hint = new Hint(step.getStep().getHints().size() + 1);
        hint.setText(text);
        step.getStep().addHint(hint);
    }

    private int restoredHintsRemaining(Fixture f) {
        TutorReply login = f.login();
        assertEquals("Authenticated", login.getStatus());
        return gson.fromJson(login.getData(), TutoringSession.class)
                .currentTask().currentStep().getHintsRemaining();
    }

    @Test void zeroLimitsBlockSubmissionsAndHintsFromTheFirstRequest() {
        Fixture f = new Fixture(0, 0);
        PendingStep step = f.saved.currentTask().currentStep();
        step.setCurrentHintIndex(0);
        addAuthoredHint(step, "Disabled by the zero hint limit");
        StudentPayload payload = new StudentPayload(step.getStep().getId());
        payload.setPendingStepId(step.getId());
        payload.setRepresentation(RepresentationKind.LAMBDA_CALCULUS);
        payload.setSelectedComponentId(101);
        ClientRequest answer = new ClientRequest(ServerRequestType.COMPLETED_STEP);
        answer.setUserId(EMAIL);
        answer.setSecurityToken(f.stored);
        answer.setData(gson.toJson(payload));
        assertEquals("AttemptsExceeded", f.tutor.request(answer).getStatus());
        ClientRequest hint = new ClientRequest(ServerRequestType.REQUEST_HINT);
        hint.setUserId(EMAIL);
        hint.setSecurityToken(f.stored);
        hint.setData(gson.toJson(payload));
        assertEquals("NoneLeft", f.tutor.request(hint).getStatus());
        assertEquals(0, step.getCurrentHintIndex());
        assertEquals(0, step.getIncorrectAttempts());
        assertFalse(step.isCompleted());
    }

    @Test void multipleChoiceAnswersOnlyCountForTheCurrentStepOccurrence() {
        Fixture f = new Fixture();
        PendingStep step = multipleChoiceStep(f);
        int writes = f.progressWrites;

        // A missing occurrence id (as an older client sent) and a mismatched one.
        for (int occurrence : new int[] {0, step.getId() + 1}) {
            for (ServerRequestType type : new ServerRequestType[] {
                    ServerRequestType.COMPLETED_STEP, ServerRequestType.MODEL_REQUEST}) {
                TutorReply reply = f.tutor.request(choiceRequest(f, type, 1200, occurrence));
                assertEquals(":ERR", reply.getStatus(), type + " with occurrence " + occurrence);
            }
        }
        assertFalse(step.isCompleted(), "A stale occurrence must not advance the student");
        assertEquals(0, step.getIncorrectAttempts());
        assertEquals(writes, f.progressWrites);

        TutorReply correct = f.tutor.request(choiceRequest(f, ServerRequestType.COMPLETED_STEP, 1200));
        assertEquals("Success", correct.getStatus());
        assertNull(correct.getRevealedAnswerId());
        assertEquals(writes + 1, f.progressWrites);
        assertTrue(step.isCompleted());
        assertEquals(0, step.getIncorrectAttempts(), "A correct answer must not use an attempt");
        assertEquals(121, f.saved.currentTask().currentStep().getStep().getId());
    }

    @Test void multipleChoiceAnswersUseAttemptsAndKeepTheirFeedback() {
        Fixture f = new Fixture(2, 2);
        PendingStep step = multipleChoiceStep(f);

        assertEquals(":ERR", f.tutor.request(choiceRequest(f, ServerRequestType.COMPLETED_STEP, null)).getStatus());
        assertEquals(0, step.getIncorrectAttempts(), "Submitting without a choice must not use an attempt");

        TutorReply plain = f.tutor.request(choiceRequest(f, ServerRequestType.COMPLETED_STEP, 1202));
        assertEquals("Incorrect", plain.getStatus());
        assertEquals("Not quite. Please try again or request a hint.", plain.getData());
        assertEquals(1, plain.getRemainingAllowance());

        TutorReply last = f.tutor.request(choiceRequest(f, ServerRequestType.COMPLETED_STEP, 1201));
        assertEquals("AttemptsExceeded", last.getStatus());
        assertEquals("Z gives back 0 whatever the input is.\n\nNo attempts remain for this step. Choose Show Answer.",
                last.getData());
        assertEquals(0, last.getRemainingAllowance());
        assertEquals(2, step.getIncorrectAttempts());

        int writes = f.progressWrites;
        assertEquals("AttemptsExceeded",
                f.tutor.request(choiceRequest(f, ServerRequestType.COMPLETED_STEP, 1200)).getStatus());
        assertEquals(writes, f.progressWrites);
        assertFalse(step.isCompleted(), "A correct choice after the last attempt must not complete the step");

        TutorReply reveal = f.tutor.request(choiceRequest(f, ServerRequestType.MODEL_REQUEST, null));
        assertEquals("Success", reveal.getStatus());
        assertEquals(1200, reveal.getRevealedAnswerId());
        assertTrue(step.isCompleted());
        assertEquals(121, f.saved.currentTask().currentStep().getStep().getId());
    }

    /** Make the fixture's current step a multiple choice step, with a step after it to advance to. */
    private PendingStep multipleChoiceStep(Fixture f) {
        PendingStep step = f.saved.currentTask().currentStep();
        Step question = step.getStep();
        question.setStudentAction(StudentActionKind.MULTIPLE_CHOICE);
        question.addChoice(choice(1200, true, null));
        question.addChoice(choice(1201, false, "Z gives back 0 whatever the input is."));
        question.addChoice(choice(1202, false, null));
        f.saved.currentTask().getTask().addStep(new Step(121));
        return step;
    }

    private ClientRequest choiceRequest(Fixture f, ServerRequestType type, Integer choiceId) {
        return choiceRequest(f, type, choiceId, f.saved.currentTask().currentStep().getId());
    }

    private ClientRequest choiceRequest(Fixture f, ServerRequestType type, Integer choiceId, int occurrence) {
        PendingStep step = f.saved.currentTask().currentStep();
        StudentPayload payload = new StudentPayload(step.getStep().getId());
        payload.setPendingStepId(occurrence);
        payload.setSelectedChoiceId(choiceId);
        ClientRequest request = new ClientRequest(type);
        request.setUserId(EMAIL);
        request.setSecurityToken(f.stored);
        request.setData(gson.toJson(payload));
        return request;
    }

    private static StepChoice choice(int id, boolean correct, String feedback) {
        StepChoice choice = new StepChoice(id);
        choice.setText("Choice " + id);
        choice.setCorrect(correct);
        choice.setFeedback(feedback);
        return choice;
    }

    @Test void logoutRevokesOldTokenAndLoginRestoresProgressWithFreshToken() {
        Fixture f = new Fixture();
        String old = f.stored;
        assertEquals("LoggedOut", f.logout(old).getStatus());
        assertEquals("", f.stored);
        assertFalse(SecurityTokens.matches(f.stored, old));
        TutorReply reply = f.login();
        assertEquals("Authenticated", reply.getStatus());
        assertNotEquals(old, f.stored);
        JsonObject restored = gson.fromJson(reply.getData(), JsonObject.class);
        assertEquals(f.stored, restored.get("securityToken").getAsString());
        assertEquals(42, restored.get("id").getAsInt());
        JsonObject task = restored.getAsJsonArray("tasks").get(0).getAsJsonObject();
        assertEquals(70, task.getAsJsonObject("task").get("id").getAsInt());
        assertEquals(300, task.getAsJsonObject("currentStep").get("id").getAsInt());
        assertEquals(120, task.getAsJsonObject("currentStep").getAsJsonObject("step").get("id").getAsInt());
        assertEquals(2, task.getAsJsonObject("currentStep").get("currentHintIndex").getAsInt());
        assertEquals(1, f.rotations);
    }

    @Test void delayedLogoutCannotRevokeNewLogin() {
        Fixture f = new Fixture();
        String old = f.stored;
        assertEquals("Authenticated", f.login().getStatus());
        String current = f.stored;
        assertEquals("InvalidToken", f.logout(old).getStatus());
        assertEquals(current, f.stored);
        assertEquals("LoggedOut", f.logout(current).getStatus());
    }

    @Test void blankWrongAndRevokedTokensAreRejectedByAuthorization() {
        Fixture f = new Fixture();
        String revoked = f.stored;
        f.logout(revoked);
        for (String token : new String[] {null, "", " ", "wrong", revoked}) {
            assertEquals("InvalidToken", f.logout(token).getStatus());
            ClientRequest protectedRequest = new ClientRequest(ServerRequestType.RESET_PASSWORD);
            protectedRequest.setUserId(EMAIL);
            protectedRequest.setSecurityToken(token);
            protectedRequest.setData("{}");
            assertEquals(":ERR", f.tutor.request(protectedRequest).getStatus());
        }
        assertFalse(SecurityTokens.matches("", ""));
    }

    @Test void recoveryAfterLogoutIssuesUsableTokenAndPasswordResetStillWorks() throws Exception {
        Fixture f = new Fixture();
        String old = f.stored;
        f.logout(old);
        Account recovery = new Account(EMAIL);
        recovery.setSecurityQuestion(0);
        recovery.setSecurityAnswer("existing-answer-hash");
        TutorReply reply = f.tutor.verifyUser(gson.toJson(recovery));
        assertEquals("Verified", reply.getStatus());
        String token = gson.fromJson(reply.getData(), String.class);
        assertFalse(token.isBlank());
        assertNotEquals(old, token);
        assertTrue(SecurityTokens.matches(f.stored, token));
        ClientRequest reset = new ClientRequest(ServerRequestType.RESET_PASSWORD);
        reset.setUserId(EMAIL);
        reset.setSecurityToken(token);
        reset.setData("{\"userId\":\"" + EMAIL + "\",\"password\":\"replacement-password\"}");
        PendingStep step = f.saved.currentTask().currentStep();
        step.setCurrentHintIndex(0);
        addAuthoredHint(step, "First hint");
        assertEquals("Hint", f.hint(token).getStatus());
        f.failPasswordReset = true;
        assertEquals(":ERR", f.tutor.request(reset).getStatus());
        assertEquals(token, f.stored);
        assertTrue(f.cache.contains(EMAIL, SecurityTokens.fingerprint(token)));
        f.failPasswordReset = false;
        assertEquals("PasswordReset", f.tutor.request(reset).getStatus());
        assertEquals("", f.stored);
        assertFalse(f.cache.contains(EMAIL, SecurityTokens.fingerprint(token)));
        assertEquals(":ERR", f.tutor.request(reset).getStatus());
        assertEquals(1, f.passwordResets);
        assertEquals(300, f.saved.currentTask().currentStep().getId());
    }

    @Test void failedAuthenticationDoesNotRotateToken() {
        Fixture f = new Fixture();
        String old = f.stored;
        assertEquals("InvalidPassword", f.tutor.signIn("{\"userId\":\"" + EMAIL + "\",\"password\":\"wrong\"}").getStatus());
        assertEquals(old, f.stored);
        assertEquals(0, f.rotations);
    }

    @Test void databaseErrorsNeverReportLogoutOrLoginSuccess() {
        Fixture f = new Fixture();
        String old = f.stored;
        f.failDatabase = true;
        assertEquals(":ERR", f.logout(old).getStatus());
        assertEquals(old, f.stored);
        assertEquals(":ERR", f.login().getStatus());
    }

    @Test void newTokensAreNonblankDistinctAndCaseSensitive() {
        String first = SecurityTokens.generate();
        String second = SecurityTokens.generate();
        assertEquals(64, first.length());
        assertNotEquals(first, second);
        assertFalse(SecurityTokens.matches("aBc", "AbC"));
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock("console-and-loggers")
    void logoutLogsRequestTypeWithoutCredentialsOrPayload() {
        Fixture f = new Fixture();
        String token = f.stored;
        ClientRequest request = new ClientRequest(ServerRequestType.LOGOUT);
        request.setUserId(EMAIL);
        request.setSecurityToken(token);
        request.setData("{\"password\":\"TEST_PASSWORD_DO_NOT_LOG\",\"securityAnswer\":\"TEST_ANSWER_DO_NOT_LOG\"}");
        try (edu.regis.merc.test.LogCapture logs = new edu.regis.merc.test.LogCapture(MercTutor.class)) {
            assertEquals("LoggedOut", f.tutor.request(request).getStatus());
            String output = logs.output();
            assertTrue(output.contains(":Logout"));
            assertFalse(output.contains(token));
            assertFalse(output.contains("TEST_PASSWORD_DO_NOT_LOG"));
            assertFalse(output.contains("TEST_ANSWER_DO_NOT_LOG"));
            assertFalse(output.contains(request.getData()));
        }
    }

    @Test void stepAndTaskAdvancementSurviveRepeatedLogoutAndTokenRotation() {
        completeTasks(false);
    }

    @Test void answerRevealAdvancesWithinAndAcrossTasks() {
        completeTasks(true);
    }

    @Test void unexpectedStepDispatchFailuresReturnCredentialSafeTutorErrors() {
        Fixture f = new Fixture();
        PendingStep broken = new PendingStep(300, new Step(120)) {
            @Override public Step getStep() {
                throw new IllegalStateException(f.stored);
            }
        };
        f.saved.currentTask().setCurrentStep(broken);
        java.util.logging.Logger logger = java.util.logging.Logger.getLogger(MercTutor.class.getName());
        java.util.List<java.util.logging.LogRecord> errors = new java.util.ArrayList<>();
        java.util.logging.Handler handler = new java.util.logging.Handler() {
            @Override public void publish(java.util.logging.LogRecord record) {
                if ("ShaTuTutor_ERR_5".equals(record.getMessage())) errors.add(record);
            }
            @Override public void flush() { }
            @Override public void close() { }
        };
        logger.addHandler(handler);
        try {
            for (ServerRequestType type : new ServerRequestType[] {
                    ServerRequestType.MODEL_REQUEST, ServerRequestType.COMPLETED_STEP, ServerRequestType.REQUEST_HINT}) {
                ClientRequest request = new ClientRequest(type);
                request.setUserId(EMAIL);
                request.setSecurityToken(f.stored);
                StudentPayload payload = new StudentPayload(120);
                payload.setPendingStepId(300);
                request.setData(gson.toJson(payload));
                TutorReply reply = f.tutor.request(request);
                assertEquals(":ERR", reply.getStatus());
                assertEquals("ShaTuTutor_ERR_5", reply.getData());
            }
        } finally {
            logger.removeHandler(handler);
        }
        assertEquals(3, errors.size());
        for (java.util.logging.LogRecord error : errors) {
            assertEquals(IllegalStateException.class.getName(), error.getThrown().getMessage());
            assertNull(error.getThrown().getCause());
        }
        assertEquals(0, f.progressWrites);
        assertFalse(broken.isCompleted());
    }

    @Test void missingOrMalformedAnswerDataDoesNotCompleteStep() {
        Fixture f = new Fixture();
        PendingStep step = f.saved.currentTask().currentStep();
        ClientRequest request = new ClientRequest(ServerRequestType.MODEL_REQUEST);
        request.setUserId(EMAIL);
        request.setSecurityToken(f.stored);
        StudentPayload payload = new StudentPayload(step.getStep().getId());
        payload.setPendingStepId(step.getId());
        request.setData(gson.toJson(payload));
        for (String data : new String[] {null, "{}", "{\"correctComponentId\":\"invalid\"}"}) {
            step.getStep().setData(data);
            TutorReply reply = f.tutor.request(request);
            assertEquals(":ERR", reply.getStatus());
            assertNull(reply.getRevealedAnswerId());
            assertSame(step, f.saved.currentTask().currentStep());
            assertFalse(step.isCompleted());
        }
    }

    @Test void missingOrMalformedGradingDataReturnsTutorErrorWithoutSaving() {
        Fixture f = new Fixture();
        PendingTask task = f.saved.currentTask();
        PendingStep step = task.currentStep();
        String token = f.stored;
        ClientRequest request = new ClientRequest(ServerRequestType.COMPLETED_STEP);
        request.setUserId(EMAIL);
        request.setSecurityToken(token);
        StudentPayload payload = new StudentPayload(step.getStep().getId());
        payload.setPendingStepId(step.getId());
        payload.setRepresentation(RepresentationKind.LAMBDA_CALCULUS);
        payload.setSelectedComponentId(101);
        request.setData(gson.toJson(payload));
        for (String data : new String[] {null, "", "null", "  \t ", "{}",
                "{\"representation\":\"LAMBDA_CALCULUS\"}"}) {
            step.getStep().setData(data);
            TutorReply reply = f.tutor.request(request);
            assertEquals(":ERR", reply.getStatus());
            assertEquals("Unable to grade this step.", reply.getData());
        }
        step.getStep().setData("{");
        TutorReply malformed = f.tutor.request(request);
        assertEquals(":ERR", malformed.getStatus());
        assertEquals("Unable to grade this step.", malformed.getData());
        assertEquals(0, f.progressWrites);
        assertSame(task, f.saved.currentTask());
        assertSame(step, task.currentStep());
        assertFalse(step.isCompleted());
        assertEquals(token, f.stored);
    }

    private void completeTasks(boolean reveal) {
        Fixture f = new Fixture();
        Problem problem = new Problem(0);
        for (int taskIndex = 0; taskIndex < 2; taskIndex++) {
            Task task = new Task(70 + taskIndex);
            task.setSequenceIndex(taskIndex);
            int first = taskIndex == 0 ? 50 : 52;
            int last = taskIndex == 0 ? 51 : 54;
            for (int stepId = first; stepId <= last; stepId++) {
                Step step = new Step(stepId);
                step.setData("{\"representation\":\"LAMBDA_CALCULUS\",\"correctComponentId\":101}");
                task.addStep(step);
            }
            problem.addTask(task);
        }
        f.saved.setProblem(problem);
        PendingTask initial = new PendingTask(problem.findTaskBySequence(0));
        initial.setCurrentStep(new PendingStep(300, initial.getTask().getSteps().get(0)));
        f.saved.setTasks(new java.util.ArrayList<>(java.util.List.of(initial)));
        for (int stepId = 50; stepId < 54; stepId++) {
            ClientRequest answer = new ClientRequest(reveal ? ServerRequestType.MODEL_REQUEST : ServerRequestType.COMPLETED_STEP);
            answer.setUserId(EMAIL);
            answer.setSecurityToken(f.stored);
            StudentPayload payload = new StudentPayload(stepId);
            payload.setPendingStepId(f.saved.currentTask().currentStep().getId());
            if (!reveal) {
                payload.setRepresentation(RepresentationKind.LAMBDA_CALCULUS);
                payload.setSelectedComponentId(102);
                answer.setData(gson.toJson(payload));
                PendingStep before = f.saved.currentTask().currentStep();
                int writes = f.progressWrites;
                assertEquals("Incorrect", f.tutor.request(answer).getStatus());
                assertEquals(writes, f.progressWrites);
                assertSame(before, f.saved.currentTask().currentStep());
                assertFalse(before.isCompleted());
                payload.setSelectedComponentId(101);
            }
            answer.setData(gson.toJson(payload));
            TutorReply reply = f.tutor.request(answer);
            assertEquals(stepId == 51 ? "TaskComplete" : "Success", reply.getStatus());
            assertEquals(reveal ? 101 : null, reply.getRevealedAnswerId());
            assertEquals(stepId + 1, f.saved.currentTask().currentStep().getStep().getId());
            String oldToken = f.stored;
            assertEquals("LoggedOut", f.logout(oldToken).getStatus());
            TutorReply login = f.login();
            assertEquals("Authenticated", login.getStatus());
            assertNotEquals(oldToken, f.stored);
            JsonObject restored = gson.fromJson(login.getData(), JsonObject.class);
            JsonObject task = restored.getAsJsonArray("tasks").get(0).getAsJsonObject();
            assertEquals(stepId + 1, task.getAsJsonObject("currentStep").getAsJsonObject("step").get("id").getAsInt());
            assertEquals(42, restored.get("id").getAsInt());
        }
    }

    private interface Call { Object invoke(String name, Object[] args) throws Throwable; }

    private static <T> T proxy(Class<T> type, Call call) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (object, method, args) -> call.invoke(method.getName(), args)));
    }
}

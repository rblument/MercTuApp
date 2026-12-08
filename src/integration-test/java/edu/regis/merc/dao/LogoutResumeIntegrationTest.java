package edu.regis.merc.dao;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import edu.regis.merc.model.Account;
import edu.regis.merc.model.PendingStep;
import edu.regis.merc.model.PendingTask;
import edu.regis.merc.model.Problem;
import edu.regis.merc.model.RecoveryRequest;
import edu.regis.merc.model.RepresentationKind;
import edu.regis.merc.model.SignInRequest;
import edu.regis.merc.model.Task;
import edu.regis.merc.model.TutoringSession;
import edu.regis.merc.svc.ClientRequest;
import edu.regis.merc.svc.MercTutor;
import edu.regis.merc.svc.ServerRequestType;
import edu.regis.merc.svc.StudentPayload;
import edu.regis.merc.svc.TutorReply;
import edu.regis.merc.view.act.SignInAction;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Real authentication and persisted progress, without sockets or native Swing windows. */
public class LogoutResumeIntegrationTest extends BaseMysqlIT {
    private final Gson gson = SignInAction.createSessionGson();
    private final SessionDAO sessions = new SessionDAO();

    // The unit starts with the zero function lesson, task 10. These are its
    // first two steps, the first step's answer (a multiple choice id), and its
    // last step, after which the problem changes to successor.
    private static final int FIRST_STEP = 57;
    private static final int FIRST_ANSWER = 571;
    private static final int SECOND_STEP = 58;
    private static final int LAST_ZERO_STEP = 63;

    private final class Fixture {
        private final String user = "logout_it_" + UUID.randomUUID() + "@example.invalid";
        private final String password = UUID.randomUUID().toString();
        private final String answer = UUID.randomUUID().toString();

        private Fixture() throws Exception {
            Account account = new Account(user);
            account.setPassword(password);
            account.setSecurityQuestion(0);
            account.setSecurityAnswer(answer);
            assertEquals("Created", new MercTutor().createAccount(gson.toJson(account)).getStatus());
        }

        private TutoringSession login() throws Exception {
            String previous = sessions.retrieveSecurityToken(user);
            TutorReply reply = new MercTutor().signIn(gson.toJson(new SignInRequest(user, password)));
            assertEquals("Authenticated", reply.getStatus());
            TutoringSession restored = gson.fromJson(reply.getData(), TutoringSession.class);
            assertFalse(restored.getSecurityToken().isBlank());
            assertFalse(previous.equals(restored.getSecurityToken()), "Successful login must rotate the token");
            assertStoredToken(restored.getSecurityToken());
            return restored;
        }

        private TutorReply request(ServerRequestType type, String token, String data) {
            ClientRequest request = new ClientRequest(type);
            request.setUserId(user);
            request.setSecurityToken(token);
            request.setData(data);
            return new MercTutor().request(request);
        }

        private void assertStoredToken(String expected) throws Exception {
            // Boolean assertions avoid printing credentials if a regression occurs.
            assertTrue(expected.equals(sessions.retrieveSecurityToken(user)), "Stored token differs from expected lifecycle state");
        }

        private void assertRejected(String token) {
            assertEquals(":ERR", request(ServerRequestType.REQUEST_HINT, token, "{\"stepId\":50,\"hintIndex\":0}").getStatus());
        }
    }

    @Test public void signInRestoresProgressAfterTheSuccessfulSubmitReplyIsDiscarded() throws Exception {
        Fixture f = new Fixture();
        TutoringSession displayed = f.login();
        assertPosition(displayed, FIRST_STEP, 10);
        String token = displayed.getSecurityToken();
        StudentPayload answer = new StudentPayload(FIRST_STEP);
        answer.setSelectedChoiceId(FIRST_ANSWER);

        // Confirm the server committed, then discard its reply instead of applying it to the client model.
        assertEquals("Success", f.request(ServerRequestType.COMPLETED_STEP, token, gson.toJson(answer)).getStatus());
        assertPosition(displayed, FIRST_STEP, 10);
        assertEquals("LoggedOut", f.request(ServerRequestType.LOGOUT, token, "").getStatus());

        TutoringSession restored = f.login();
        assertEquals(displayed.getId(), restored.getId());
        assertPosition(restored, SECOND_STEP, 10);
        assertNotEquals(token, restored.getSecurityToken());
    }

    @Test public void logoutLoginRestoresEveryStepAndCompletesTheSeededUnit() throws Exception {
        completeSeededUnit(false);
    }

    @Test public void answerRevealsPersistAcrossLogoutAndCompleteTheSeededUnit() throws Exception {
        completeSeededUnit(true);
    }

    private void completeSeededUnit(boolean reveal) throws Exception {
        Fixture f = new Fixture();
        TutoringSession current = f.login();
        int sessionId = current.getId();
        long startDate = current.getStartDate().getTimeInMillis();
        // The zero function lesson mixes multiple choice steps, answered with
        // a choice id, and selection steps, answered with a component of one
        // representation. A null representation marks a multiple choice step.
        RepresentationKind lambda = RepresentationKind.LAMBDA_CALCULUS;
        RepresentationKind mu = RepresentationKind.MU_RECURSIVE;
        int[] steps = {57, 58, 59, 50, 51, 60, 61, 62, 63, 52, 53, 54, 55, 56};
        int[] answers = {571, 2001, 592, 101, 102, 600, 2002, 621, 632, 245, 243, 246, 262, 263};
        // A wrong choice is a real one that carries feedback; a wrong component
        // is one the representation never draws.
        int[] wrongAnswers = {570, 3001, 590, 1101, 1102, 601, 3002, 620, 630, 1245, 1243, 1246, 1262, 1263};
        RepresentationKind[] kinds = {null, mu, null, lambda, lambda, null, mu, null, null,
            lambda, lambda, lambda, lambda, lambda};
        int[] nextSteps = {58, 59, 50, 51, 60, 61, 62, 63, 52, 53, 54, 55, 56, 56};
        int[] tasks = {10, 10, 10, 10, 10, 10, 10, 10, 11, 11, 11, 12, 12, 12};
        int[] problems = {0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 2, 2, 2};
        List<List<Object>> before = assessment(f.user);
        assertFalse(before.isEmpty(), "Fixture must have an assessment to protect");
        String[] statuses = {
            "Success",
            "Success",
            "Success",
            "Success",
            "Success",
            "Success",
            "Success",
            "Success",
            "ProblemComplete",
            "Success",
            "Success",
            "ProblemComplete",
            "Success",
            "UnitComplete"
        };
        for (int i = 0; i < steps.length; i++) {
            assertEquals(steps[i], current.currentTask().currentStep().getStep().getId());
            StudentPayload payload = new StudentPayload(steps[i]);
            TutorReply reply;
            if (reveal) {
                payload.setPendingStepId(current.currentTask().currentStep().getId());
                reply = f.request(ServerRequestType.MODEL_REQUEST, current.getSecurityToken(), gson.toJson(payload));
                assertEquals(answers[i], reply.getRevealedAnswerId());
                TutorReply duplicate = f.request(ServerRequestType.MODEL_REQUEST,
                        current.getSecurityToken(), gson.toJson(payload));
                assertEquals(":ERR", duplicate.getStatus());
                assertEquals("The requested step is no longer current or is already finished. Sign in again to resume.",
                        duplicate.getData());
                assertNull(duplicate.getRevealedAnswerId());
            } else {
                boolean choice = kinds[i] == null;
                answer(payload, kinds[i], wrongAnswers[i]);
                TutorReply wrong = f.request(ServerRequestType.COMPLETED_STEP,
                        current.getSecurityToken(), gson.toJson(payload));
                assertEquals("Incorrect", wrong.getStatus());
                if (choice) {
                    assertFalse(wrong.getData().startsWith("Not quite"),
                            "A wrong choice on step " + steps[i] + " should get its own feedback");
                }
                assertPosition(sessions.retrieve(f.user), steps[i], current.currentTask().getTask().getId());
                answer(payload, kinds[i], answers[i]);
                reply = f.request(ServerRequestType.COMPLETED_STEP, current.getSecurityToken(), gson.toJson(payload));
                assertNull(reply.getRevealedAnswerId());
            }
            assertEquals(statuses[i], reply.getStatus());
            TutoringSession returned = gson.fromJson(reply.getData(), TutoringSession.class);
            TutoringSession saved = sessions.retrieve(f.user);
            assertPosition(returned, nextSteps[i], tasks[i]);
            assertPosition(saved, nextSteps[i], tasks[i]);
            assertEquals(problems[i], saved.getProblem().getId());
            String oldToken = current.getSecurityToken();
            assertEquals("LoggedOut", f.request(ServerRequestType.LOGOUT, oldToken, "").getStatus());
            f.assertStoredToken("");
            f.assertRejected(oldToken);
            current = f.login();
            assertEquals(sessionId, current.getId());
            assertEquals(startDate, current.getStartDate().getTimeInMillis());
            assertPosition(current, nextSteps[i], tasks[i]);
            assertEquals("InvalidToken", f.request(ServerRequestType.LOGOUT, oldToken, "").getStatus());
            f.assertStoredToken(current.getSecurityToken());
        }
        assertTrue(current.currentTask().currentStep().isCompleted());
        assertEquals(before, assessment(f.user));
        try (Connection conn = DriverManager.getConnection(MySqlDAO.getURL());
                PreparedStatement statement = conn.prepareStatement(
                        "SELECT StepId FROM PendingStep WHERE SessionId = ? AND IsCompleted = 1 ORDER BY StepId")) {
            statement.setInt(1, sessionId);
            List<Integer> completed = new ArrayList<>();
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) completed.add(result.getInt(1));
            }
            assertEquals(List.of(50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63), completed);
        }
    }

    /**
     * Fill in an answer: a choice id when there is no representation (a
     * multiple choice step), otherwise a component of that representation.
     */
    private static void answer(StudentPayload payload, RepresentationKind representation, int id) {
        if (representation == null) {
            payload.setSelectedChoiceId(id);
        } else {
            payload.setRepresentation(representation);
            payload.setSelectedComponentId(id);
        }
    }

    /** Press Show Answer until the saved session reaches the given step. */
    private void revealUntil(Fixture f, String token, int stepId) throws Exception {
        TutoringSession current = sessions.retrieve(f.user);
        while (current.currentTask().currentStep().getStep().getId() != stepId) {
            assertEquals("Success", f.request(ServerRequestType.MODEL_REQUEST, token, revealData(current)).getStatus());
            current = sessions.retrieve(f.user);
        }
    }

    @Test public void revealRequiresTheCurrentOccurrenceAndCurrentToken() throws Exception {
        Fixture f = new Fixture();
        TutoringSession first = f.login();
        TutoringSession current = f.login();
        String reveal = revealData(current);
        for (String token : new String[] {null, "", "invalid", first.getSecurityToken()}) {
            assertEquals(":ERR", f.request(ServerRequestType.MODEL_REQUEST, token, reveal).getStatus());
        }
        String token = current.getSecurityToken();
        int occurrence = current.currentTask().currentStep().getId();
        for (String data : new String[] {"null", "[]", "{\"stepId\":" + FIRST_STEP + "}",
                gson.toJson(new StudentPayload(SECOND_STEP))}) {
            assertEquals(":ERR", f.request(ServerRequestType.MODEL_REQUEST, token, data).getStatus());
        }
        StudentPayload wrongOccurrence = new StudentPayload(FIRST_STEP);
        wrongOccurrence.setPendingStepId(occurrence + 1);
        assertEquals(":ERR", f.request(ServerRequestType.MODEL_REQUEST, token, gson.toJson(wrongOccurrence)).getStatus());
        StudentPayload wrongStep = new StudentPayload(SECOND_STEP);
        wrongStep.setPendingStepId(occurrence);
        assertEquals(":ERR", f.request(ServerRequestType.MODEL_REQUEST, token, gson.toJson(wrongStep)).getStatus());

        assertEquals("LoggedOut", f.request(ServerRequestType.LOGOUT, token, "").getStatus());
        assertEquals(":ERR", f.request(ServerRequestType.MODEL_REQUEST, token, reveal).getStatus());
        TutoringSession saved = sessions.retrieve(f.user);
        assertPosition(saved, FIRST_STEP, 10);
        assertEquals(occurrence, saved.currentTask().currentStep().getId());
        assertFalse(saved.currentTask().currentStep().isCompleted());
    }

    @Test public void progressWriteRechecksTokenAfterAuthentication() throws Exception {
        Fixture f = new Fixture();
        TutoringSession stale = f.login();
        String oldToken = stale.getSecurityToken();
        String rotated = f.login().getSecurityToken();
        PendingStep finished = stale.currentTask().currentStep();
        finished.setIsCompleted(true);
        assertTrue(stale.currentTask().advanceStep());
        assertFalse(sessions.saveProgress(stale, finished, oldToken, false));
        assertTrue(sessions.revokeSecurityToken(f.user, rotated));
        assertFalse(sessions.saveProgress(stale, finished, rotated, false));
        TutoringSession saved = sessions.retrieve(f.user);
        assertPosition(saved, FIRST_STEP, 10);
        assertFalse(saved.currentTask().currentStep().isCompleted());
        f.assertStoredToken("");
    }

    @Test public void progressWriteRejectsAStepThatAdvancedAfterItWasRead() throws Exception {
        Fixture f = new Fixture();
        TutoringSession stale = f.login();
        String token = stale.getSecurityToken();
        String data = revealData(stale);
        assertEquals("Success", f.request(ServerRequestType.MODEL_REQUEST, token, data).getStatus());
        PendingStep finished = stale.currentTask().currentStep();
        finished.setIsCompleted(true);
        assertTrue(stale.currentTask().advanceStep());
        assertFalse(sessions.saveProgress(stale, finished, token, false));
        assertPosition(sessions.retrieve(f.user), SECOND_STEP, 10);
        try (Connection conn = DriverManager.getConnection(MySqlDAO.getURL());
                PreparedStatement stmt = conn.prepareStatement("SELECT COUNT(*) FROM PendingStep WHERE SessionId = ?")) {
            stmt.setInt(1, stale.getId());
            try (ResultSet rows = stmt.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(2, rows.getInt(1));
            }
        }
    }

    @Test public void failedBoundaryWriteRollsBackCompletionAndProblemChange() throws Exception {
        Fixture f = new Fixture();
        TutoringSession initial = f.login();
        String token = initial.getSecurityToken();
        // Work through the zero function lesson to its last step, where the
        // next answer moves the session to the successor problem.
        revealUntil(f, token, LAST_ZERO_STEP);
        TutoringSession failed = sessions.retrieve(f.user);
        String retry = revealData(failed);
        PendingStep finished = failed.currentTask().currentStep();
        finished.setIsCompleted(true);
        Problem next = new ProblemDAO().retrieve(1);
        failed.setProblem(next);
        // Failure occurs when writing the destination, after updating completion and problem.
        failed.setTasks(new ArrayList<>(List.of(new PendingTask(next.findTaskBySequence(0)))));
        assertThrows(edu.regis.merc.err.NonRecoverableException.class,
                () -> sessions.saveProgress(failed, finished, token, true));

        TutoringSession saved = sessions.retrieve(f.user);
        assertEquals(0, saved.getProblem().getId());
        assertPosition(saved, LAST_ZERO_STEP, 10);
        assertFalse(saved.currentTask().currentStep().isCompleted());
        assertEquals("ProblemComplete", f.request(ServerRequestType.MODEL_REQUEST, token, retry).getStatus());
        assertPosition(sessions.retrieve(f.user), 52, 11);
    }

    private String revealData(TutoringSession session) {
        PendingStep current = session.currentTask().currentStep();
        StudentPayload payload = new StudentPayload(current.getStep().getId());
        payload.setPendingStepId(current.getId());
        return gson.toJson(payload);
    }

    private List<List<Object>> assessment(String user) throws Exception {
        try (Connection conn = DriverManager.getConnection(MySqlDAO.getURL());
                PreparedStatement stmt = conn.prepareStatement("""
                    SELECT AssessmentLevel, Exposures, Successes, Hints
                    FROM Assessment WHERE UserId = ? ORDER BY Id
                    """)) {
            stmt.setString(1, user);
            try (ResultSet rows = stmt.executeQuery()) {
                List<List<Object>> snapshot = new ArrayList<>();
                while (rows.next()) {
                    snapshot.add(List.of(rows.getString(1), rows.getInt(2), rows.getInt(3), rows.getInt(4)));
                }
                return snapshot;
            }
        }
    }

    @Test public void loginRotationRejectsOldBlankAndDelayedLogoutTokens() throws Exception {
        Fixture f = new Fixture();
        String first = f.login().getSecurityToken();
        String newest = f.login().getSecurityToken();
        assertEquals("InvalidToken", f.request(ServerRequestType.LOGOUT, first, "").getStatus());
        f.assertStoredToken(newest);
        for (String invalid : new String[] {null, "", " ", first}) f.assertRejected(invalid);
        assertEquals("LoggedOut", f.request(ServerRequestType.LOGOUT, newest, "").getStatus());
        f.assertRejected(newest);
        assertEquals("InvalidToken", f.request(ServerRequestType.LOGOUT, newest, "").getStatus());
        f.assertStoredToken("");
    }

    @Test public void concurrentRequestsRecheckWarmTokensAfterIndependentDatabaseChanges() throws Exception {
        Fixture f = new Fixture();
        String original = f.login().getSecurityToken();
        String hint = "{\"stepId\":50,\"hintIndex\":0}";
        assertEquals("Hint", f.request(ServerRequestType.REQUEST_HINT, original, hint).getStatus());

        // Change the database via an independent DAO so no tutor invalidation runs.
        String replacement = UUID.randomUUID().toString();
        sessions.replaceSecurityToken(f.user, replacement);
        assertEquals(":ERR", f.request(ServerRequestType.REQUEST_HINT, original, hint).getStatus());
        assertEquals("Hint", f.request(ServerRequestType.REQUEST_HINT, replacement, hint).getStatus());
        try (var requests = Executors.newFixedThreadPool(2)) {
            var stale = requests.submit(() -> f.request(ServerRequestType.REQUEST_HINT, original, hint));
            var current = requests.submit(() -> f.request(ServerRequestType.REQUEST_HINT, replacement, hint));
            assertEquals(":ERR", stale.get(10, TimeUnit.SECONDS).getStatus());
            assertEquals("Hint", current.get(10, TimeUnit.SECONDS).getStatus());

            assertTrue(sessions.revokeSecurityToken(f.user, replacement));
            var first = requests.submit(() -> f.request(ServerRequestType.REQUEST_HINT, replacement, hint));
            var second = requests.submit(() -> f.request(ServerRequestType.REQUEST_HINT, replacement, hint));
            assertEquals(":ERR", first.get(10, TimeUnit.SECONDS).getStatus());
            assertEquals(":ERR", second.get(10, TimeUnit.SECONDS).getStatus());
        }
    }

    @Test public void staleProgressCannotRestoreRevokedOrSupersededTokens() throws Exception {
        for (boolean revoked : new boolean[] {true, false}) {
            Fixture f = new Fixture();
            TutoringSession stale = f.login();
            String oldToken = stale.getSecurityToken();
            String expected;
            if (revoked) {
                assertEquals("LoggedOut", f.request(ServerRequestType.LOGOUT, oldToken, "").getStatus());
                expected = "";
            } else {
                expected = f.login().getSecurityToken();
            }
            // Model a request already authenticated before logout or the newer login.
            stale.currentTask().currentStep().setIsCompleted(true);
            assertTrue(stale.currentTask().advanceStep());
            sessions.updateCurrentStep(stale);
            f.assertStoredToken(expected);
            assertPosition(sessions.retrieve(f.user), SECOND_STEP, 10);
            Problem next = new ProblemDAO().retrieve(1);
            Task task = next.findTaskBySequence(0);
            PendingTask pending = new PendingTask(task);
            pending.setCurrentStep(new PendingStep(task.getCurrentStep()));
            stale.setProblem(next);
            stale.setTasks(new ArrayList<>(List.of(pending)));
            sessions.updateCurrentTask(stale);
            sessions.update(stale);
            f.assertStoredToken(expected);
            f.assertRejected(oldToken);
            assertPosition(f.login(), 52, 11);
        }
    }

    @Test public void passwordRecoveryAfterLogoutKeepsQuestionAndProgress() throws Exception {
        Fixture f = new Fixture();
        TutoringSession original = f.login();
        assertEquals("LoggedOut", f.request(ServerRequestType.LOGOUT, original.getSecurityToken(), "").getStatus());
        MercTutor tutor = new MercTutor();
        assertEquals("SecurityQuestion", tutor.getSecurityQuestion(gson.toJson(new RecoveryRequest(f.user, null))).getStatus());
        TutorReply recovery = tutor.verifyUser(gson.toJson(new RecoveryRequest(f.user, f.answer)));
        assertEquals("Verified", recovery.getStatus());
        String recoveryToken = gson.fromJson(recovery.getData(), String.class);
        f.assertStoredToken(recoveryToken);
        f.assertRejected(original.getSecurityToken());
        Account replacement = new Account(f.user);
        assertEquals(":ERR", f.request(ServerRequestType.RESET_PASSWORD, recoveryToken, gson.toJson(replacement)).getStatus());
        f.assertStoredToken(recoveryToken);
        String newPassword = UUID.randomUUID().toString();
        replacement.setPassword(newPassword);
        assertEquals("PasswordReset", f.request(ServerRequestType.RESET_PASSWORD, recoveryToken, gson.toJson(replacement)).getStatus());
        f.assertStoredToken("");
        replacement.setPassword(UUID.randomUUID().toString());
        assertEquals(":ERR", f.request(ServerRequestType.RESET_PASSWORD, recoveryToken, gson.toJson(replacement)).getStatus());
        f.assertRejected(recoveryToken);
        TutorReply login = tutor.signIn(gson.toJson(new SignInRequest(f.user, newPassword)));
        assertEquals("Authenticated", login.getStatus());
        TutoringSession restored = gson.fromJson(login.getData(), TutoringSession.class);
        assertEquals(original.getId(), restored.getId());
        assertPosition(restored, FIRST_STEP, 10);
        Account saved = new AccountDAO().retrieve(f.user);
        assertEquals(0, saved.getSecurityQuestion());
        assertTrue(f.answer.equals(saved.getSecurityAnswer()), "Recovery must preserve the existing answer");
    }

    @Test public void invalidAndExpiredResetTokensNeverReachPasswordHashing() throws Exception {
        Fixture f = new Fixture();
        String oldToken = f.login().getSecurityToken();
        String currentToken = f.login().getSecurityToken();
        AccountDAO accounts = new AccountDAO() {
            @Override String getPasswordHash(String password, String salt) {
                return fail("An invalid or expired token reached password hashing");
            }
        };

        assertFalse(accounts.resetPassword(f.user, UUID.randomUUID().toString(), "replacement"));
        assertFalse(accounts.resetPassword(f.user, oldToken, "replacement"));
        f.assertStoredToken(currentToken);
        assertTrue(sessions.revokeSecurityToken(f.user, currentToken));
        assertFalse(accounts.resetPassword(f.user, currentToken, "replacement"));
        f.assertStoredToken("");
        assertTrue(accounts.validatePassword(f.user, f.password).isPresent());
    }

    @Test public void tokenRevokedOrRotatedAfterValidationCannotResetPassword() throws Exception {
        Fixture f = new Fixture();
        String replacement = UUID.randomUUID().toString();
        for (boolean rotate : new boolean[] {false, true}) {
            String token = f.login().getSecurityToken();
            String rotatedToken = UUID.randomUUID().toString();
            AccountDAO accounts = new AccountDAO() {
                @Override String getPasswordHash(String password, String salt) {
                    // The DAO has validated the original token. Change it through a second connection.
                    assertDoesNotThrow(() -> {
                        if (rotate) sessions.replaceSecurityToken(f.user, rotatedToken);
                        else assertTrue(sessions.revokeSecurityToken(f.user, token));
                    });
                    return super.getPasswordHash(password, salt);
                }
            };

            assertFalse(accounts.resetPassword(f.user, token, replacement));
            f.assertStoredToken(rotate ? rotatedToken : "");
            assertTrue(accounts.validatePassword(f.user, f.password).isPresent());
            assertTrue(accounts.validatePassword(f.user, replacement).isEmpty());
        }
    }

    private void assertPosition(TutoringSession session, int stepId, int taskId) {
        assertEquals(stepId, session.currentTask().currentStep().getStep().getId());
        assertEquals(taskId, session.currentTask().getTask().getId());
    }
    // Unique fixtures remain in the disposable database for inspection; existing suites clean up their own fixtures.
}

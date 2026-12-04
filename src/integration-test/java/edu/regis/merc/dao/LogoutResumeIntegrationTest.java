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
import edu.regis.merc.err.NonRecoverableException;
import edu.regis.merc.svc.AccountSvc;
import edu.regis.merc.svc.ClientRequest;
import edu.regis.merc.svc.MercTutor;
import edu.regis.merc.svc.ServerRequestType;
import edu.regis.merc.svc.SessionSvc;
import edu.regis.merc.svc.StudentPayload;
import edu.regis.merc.svc.StudentModelSvc;
import edu.regis.merc.svc.TutorReply;
import edu.regis.merc.view.act.SignInAction;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Real authentication and persisted progress, without sockets or native Swing windows. */
public class LogoutResumeIntegrationTest extends BaseMysqlIT {
    private final Gson gson = SignInAction.createSessionGson();
    private final SessionDAO sessions = new SessionDAO();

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
            return request(new MercTutor(), type, token, data);
        }

        private TutorReply request(MercTutor tutor, ServerRequestType type, String token, String data) {
            ClientRequest request = new ClientRequest(type);
            request.setUserId(user);
            request.setSecurityToken(token);
            request.setData(data);
            return tutor.request(request);
        }

        private void assertStoredToken(String expected) throws Exception {
            // Boolean assertions avoid printing credentials if a regression occurs.
            assertTrue(expected.equals(sessions.retrieveSecurityToken(user)), "Stored token differs from expected lifecycle state");
        }

        private void assertRejected(String token) {
            assertEquals(":ERR", request(ServerRequestType.REQUEST_HINT, token, "{\"stepId\":50,\"hintIndex\":0}").getStatus());
        }
    }

    @Test public void malformedSubmissionsLeavePersistedAttemptsUnchanged() throws Exception {
        Fixture f = new Fixture();
        TutoringSession current = f.login();
        PendingStep step = current.currentTask().currentStep();
        String occurrence = "\"stepId\":50,\"pendingStepId\":" + step.getId();
        for (String data : List.of("{", "null", "{" + occurrence + "}",
                "{" + occurrence + ",\"representation\":\"LAMBDA_CALCULUS\"}",
                "{" + occurrence + ",\"selectedComponentId\":999}")) {
            assertEquals(":ERR", f.request(ServerRequestType.COMPLETED_STEP, current.getSecurityToken(), data).getStatus());
        }
        TutoringSession saved = sessions.retrieve(f.user);
        assertPosition(saved, 50, 10);
        assertEquals(0, saved.currentTask().currentStep().getIncorrectAttempts());
        assertFalse(saved.currentTask().currentStep().isCompleted());
    }

    @Test public void malformedStoredGradingDataReturnsGenericErrorWithoutSpendingAnAttempt() throws Exception {
        Fixture f = new Fixture();
        TutoringSession current = f.login();
        PendingStep step = current.currentTask().currentStep();
        StudentPayload payload = new StudentPayload(50);
        payload.setPendingStepId(step.getId());
        payload.setRepresentation(RepresentationKind.LAMBDA_CALCULUS);
        payload.setSelectedComponentId(999);

        try (Connection conn = DriverManager.getConnection(MySqlDAO.getURL());
                PreparedStatement update = conn.prepareStatement("UPDATE Step SET Data = ? WHERE Id = ?")) {
            update.setInt(2, step.getStep().getId());
            try {
                update.setString(1, "{\"correctComponentId\":\"private-grading-data\"}");
                assertEquals(1, update.executeUpdate());
                TutorReply storedError = f.request(ServerRequestType.COMPLETED_STEP,
                        current.getSecurityToken(), gson.toJson(payload));
                assertEquals(":ERR", storedError.getStatus());
                assertEquals("Unable to grade this step.", storedError.getData());
                TutorReply clientError = f.request(ServerRequestType.COMPLETED_STEP, current.getSecurityToken(), "{");
                assertEquals(":ERR", clientError.getStatus());
                assertEquals("Invalid tutoring step or answer data.", clientError.getData());
            } finally {
                update.setString(1, step.getStep().getData());
                update.executeUpdate();
            }
        }

        PendingStep saved = sessions.retrieve(f.user).currentTask().currentStep();
        assertEquals(step.getId(), saved.getId());
        assertEquals(0, saved.getIncorrectAttempts());
        assertFalse(saved.isCompleted());
    }

    @Test public void signInRestoresProgressAfterTheSuccessfulSubmitReplyIsDiscarded() throws Exception {
        Fixture f = new Fixture();
        TutoringSession displayed = f.login();
        assertPosition(displayed, 50, 10);
        String token = displayed.getSecurityToken();
        // Confirm the server committed, then discard its reply instead of applying it to the client model.
        assertEquals("Success", stepRequest(f, displayed, ServerRequestType.COMPLETED_STEP, 101).getStatus());
        assertPosition(displayed, 50, 10);
        assertEquals("LoggedOut", f.request(ServerRequestType.LOGOUT, token, "").getStatus());

        TutoringSession restored = f.login();
        assertEquals(displayed.getId(), restored.getId());
        assertPosition(restored, 51, 10);
        assertNotEquals(token, restored.getSecurityToken());
    }

    @Test public void logoutLoginRestoresEveryStepAndCompletesTheSeededUnit() throws Exception {
        Fixture f = new Fixture();
        TutoringSession current = f.login();
        int sessionId = current.getId();
        long startDate = current.getStartDate().getTimeInMillis();
        int[] steps = {50, 51, 52, 53, 54, 55, 56};
        int[] answers = {101, 102, 245, 243, 246, 262, 263};
        int[] nextSteps = {51, 52, 53, 54, 55, 56, 56};
        int[] tasks = {10, 11, 11, 11, 12, 12, 12};
        int[] problems = {0, 1, 1, 1, 2, 2, 2};
        String[] statuses = {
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
            payload.setPendingStepId(current.currentTask().currentStep().getId());
            payload.setRepresentation(RepresentationKind.LAMBDA_CALCULUS);
            payload.setSelectedComponentId(answers[i]);
            TutorReply reply = f.request(ServerRequestType.COMPLETED_STEP, current.getSecurityToken(), gson.toJson(payload));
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
        try (Connection conn = DriverManager.getConnection(MySqlDAO.getURL());
                PreparedStatement statement = conn.prepareStatement(
                        "SELECT StepId FROM PendingStep WHERE SessionId = ? AND IsCompleted = 1 ORDER BY StepId")) {
            statement.setInt(1, sessionId);
            List<Integer> completed = new ArrayList<>();
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) completed.add(result.getInt(1));
            }
            assertEquals(List.of(50, 51, 52, 53, 54, 55, 56), completed);
        }
    }

    @Test public void allowancesPersistAndFreshOccurrencesStartAtZero() throws Exception {
        Fixture f = new Fixture();
        TutoringSession current = f.login();
        assertEquals(3, current.currentTask().currentStep().getAttemptsRemaining());
        assertEquals(2, current.currentTask().currentStep().getHintsRemaining());
        String firstToken = current.getSecurityToken();
        TutorReply firstHint = stepRequest(f, current, ServerRequestType.REQUEST_HINT, null);
        assertEquals("Hint", firstHint.getStatus());
        assertTrue(firstHint.getData().contains("first variable"));
        assertEquals(1, firstHint.getRemainingAllowance());
        assertEquals("Incorrect", stepRequest(f, current, ServerRequestType.COMPLETED_STEP, 999).getStatus());

        assertEquals("LoggedOut", f.request(ServerRequestType.LOGOUT, firstToken, "").getStatus());
        assertEquals(":ERR", stepRequest(f, current, ServerRequestType.REQUEST_HINT, null).getStatus());
        current = f.login();
        PendingStep restored = current.currentTask().currentStep();
        assertEquals(1, restored.getIncorrectAttempts());
        assertEquals(1, restored.getCurrentHintIndex());
        assertEquals(2, restored.getAttemptsRemaining());
        assertEquals(1, restored.getHintsRemaining());

        TutorReply secondHint = stepRequest(f, current, ServerRequestType.REQUEST_HINT, null);
        assertEquals("Hint", secondHint.getStatus());
        assertTrue(secondHint.getData().contains("letter s"));
        assertEquals(0, secondHint.getRemainingAllowance());
        assertEquals("NoneLeft", stepRequest(f, current, ServerRequestType.REQUEST_HINT, null).getStatus());

        TutorReply correct = stepRequest(f, current, ServerRequestType.COMPLETED_STEP, 101);
        assertEquals("Success", correct.getStatus());
        assertEquals(":ERR", stepRequest(f, current, ServerRequestType.REQUEST_HINT, null).getStatus());
        assertEquals(":ERR", stepRequest(f, current, ServerRequestType.COMPLETED_STEP, 999).getStatus());
        TutoringSession saved = sessions.retrieve(f.user);
        assertPosition(saved, 51, 10);
        assertEquals(0, saved.currentTask().currentStep().getIncorrectAttempts());
        assertEquals(0, saved.currentTask().currentStep().getCurrentHintIndex());
        try (Connection conn = DriverManager.getConnection(MySqlDAO.getURL());
                PreparedStatement stmt = conn.prepareStatement(
                        "SELECT IncorrectAttempts, CurrentHintIndex FROM PendingStep WHERE Id = ?")) {
            stmt.setInt(1, restored.getId());
            try (ResultSet rows = stmt.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(1, rows.getInt(1), "A correct answer must not consume an attempt");
                assertEquals(2, rows.getInt(2));
            }
        }
    }

    @Test public void concurrentRequestsCannotExceedEitherAllowance() throws Exception {
        Fixture f = new Fixture();
        TutoringSession current = f.login();
        for (int i = 0; i < 2; i++) {
            assertEquals("Incorrect", stepRequest(f, current, ServerRequestType.COMPLETED_STEP, 999).getStatus());
        }
        assertEquals("Hint", stepRequest(f, current, ServerRequestType.REQUEST_HINT, null).getStatus());
        try (var requests = Executors.newFixedThreadPool(2)) {
            var firstAttempt = requests.submit(() -> stepRequest(f, current, ServerRequestType.COMPLETED_STEP, 999));
            var secondAttempt = requests.submit(() -> stepRequest(f, current, ServerRequestType.COMPLETED_STEP, 999));
            assertEquals("AttemptsExceeded", firstAttempt.get(10, TimeUnit.SECONDS).getStatus());
            assertEquals("AttemptsExceeded", secondAttempt.get(10, TimeUnit.SECONDS).getStatus());
            var firstHint = requests.submit(() -> stepRequest(f, current, ServerRequestType.REQUEST_HINT, null));
            var secondHint = requests.submit(() -> stepRequest(f, current, ServerRequestType.REQUEST_HINT, null));
            List<String> statuses = new ArrayList<>(List.of(firstHint.get(10, TimeUnit.SECONDS).getStatus(),
                    secondHint.get(10, TimeUnit.SECONDS).getStatus()));
            statuses.sort(String::compareTo);
            assertEquals(List.of("Hint", "NoneLeft"), statuses);
        }
        assertEquals("AttemptsExceeded", stepRequest(f, current, ServerRequestType.COMPLETED_STEP, 101).getStatus());
        PendingStep stale = current.currentTask().currentStep();
        stale.setIsCompleted(true);
        assertTrue(current.currentTask().advanceStep());
        assertEquals(SessionSvc.SubmissionSave.EXHAUSTED,
                sessions.saveCorrectStep(current, stale, current.getSecurityToken(), 3));
        TutoringSession saved = sessions.retrieve(f.user);
        assertPosition(saved, 50, 10);
        assertEquals(3, saved.currentTask().currentStep().getIncorrectAttempts());
        assertEquals(2, saved.currentTask().currentStep().getCurrentHintIndex());
        assertFalse(saved.currentTask().currentStep().isCompleted());
    }

    private TutorReply stepRequest(Fixture f, TutoringSession session, ServerRequestType type, Integer answer) {
        return stepRequest(new MercTutor(), f, session, type, answer);
    }

    private TutorReply stepRequest(MercTutor tutor, Fixture f, TutoringSession session,
            ServerRequestType type, Integer answer) {
        PendingStep step = session.currentTask().currentStep();
        StudentPayload payload = new StudentPayload(step.getStep().getId());
        payload.setPendingStepId(step.getId());
        payload.setHintIndex(999); // The server must ignore the client index.
        if (answer != null) {
            payload.setRepresentation(RepresentationKind.LAMBDA_CALCULUS);
            payload.setSelectedComponentId(answer);
        }
        return f.request(tutor, type, session.getSecurityToken(), gson.toJson(payload));
    }

    @Test public void correctSubmissionWinningTheRaceLeavesTheFinalAttemptUnspent() throws Exception {
        raceFinalAttempt(true);
    }

    @Test public void finalIncorrectSubmissionWinningTheRaceBlocksTheCorrectAnswer() throws Exception {
        raceFinalAttempt(false);
    }

    private void raceFinalAttempt(boolean correctFirst) throws Exception {
        Fixture f = new Fixture();
        TutoringSession current = f.login();
        assertEquals("Incorrect", stepRequest(f, current, ServerRequestType.COMPLETED_STEP, 999).getStatus());
        assertEquals("Incorrect", stepRequest(f, current, ServerRequestType.COMPLETED_STEP, 999).getStatus());

        CountDownLatch atWrite = new CountDownLatch(2);
        CountDownLatch firstWriteFinished = new CountDownLatch(1);
        // Both handlers must reach persistence before either can write. The writes themselves use MySQL.
        SessionDAO orderedWrites = new SessionDAO() {
            @Override public SubmissionSave saveCorrectStep(TutoringSession session, PendingStep answered,
                    String token, int attemptLimit) throws NonRecoverableException {
                try {
                    awaitTurn(correctFirst);
                    return super.saveCorrectStep(session, answered, token, attemptLimit);
                } finally {
                    if (correctFirst) firstWriteFinished.countDown();
                }
            }

            @Override public StepUsage consumeStepAllowance(int sessionId, PendingStep step,
                    String token, StepCounter counter, int limit) throws NonRecoverableException {
                try {
                    awaitTurn(!correctFirst);
                    return super.consumeStepAllowance(sessionId, step, token, counter, limit);
                } finally {
                    if (!correctFirst) firstWriteFinished.countDown();
                }
            }

            private void awaitTurn(boolean first) {
                atWrite.countDown();
                await(atWrite);
                if (!first) await(firstWriteFinished);
            }
        };
        var constructor = MercTutor.class.getDeclaredConstructor(SessionSvc.class, AccountSvc.class, StudentModelSvc.class);
        constructor.setAccessible(true);
        MercTutor correctTutor = constructor.newInstance(orderedWrites, null, null);
        MercTutor incorrectTutor = constructor.newInstance(orderedWrites, null, null);
        try (var requests = Executors.newFixedThreadPool(2)) {
            var correct = requests.submit(() -> stepRequest(correctTutor, f, current, ServerRequestType.COMPLETED_STEP, 101));
            var wrong = requests.submit(() -> stepRequest(incorrectTutor, f, current, ServerRequestType.COMPLETED_STEP, 999));
            assertEquals(correctFirst ? "Success" : "AttemptsExceeded", correct.get(15, TimeUnit.SECONDS).getStatus());
            assertEquals(correctFirst ? ":ERR" : "AttemptsExceeded", wrong.get(15, TimeUnit.SECONDS).getStatus());
        }

        TutoringSession saved = sessions.retrieve(f.user);
        assertPosition(saved, correctFirst ? 51 : 50, 10);
        assertEquals(correctFirst ? 0 : 3, saved.currentTask().currentStep().getIncorrectAttempts());
        try (Connection conn = DriverManager.getConnection(MySqlDAO.getURL());
                PreparedStatement stmt = conn.prepareStatement("SELECT IncorrectAttempts, IsCompleted FROM PendingStep WHERE Id = ?")) {
            stmt.setInt(1, current.currentTask().currentStep().getId());
            try (ResultSet rows = stmt.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(correctFirst ? 2 : 3, rows.getInt(1));
                assertEquals(correctFirst, rows.getBoolean(2));
            }
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS), "Both submissions must reach the guarded write");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError(ex);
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
        TutoringSession currentSession = f.login();
        String original = currentSession.getSecurityToken();
        StudentPayload payload = new StudentPayload(50);
        payload.setPendingStepId(currentSession.currentTask().currentStep().getId());
        String hint = gson.toJson(payload);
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
            assertEquals("NoneLeft", current.get(10, TimeUnit.SECONDS).getStatus());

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
            assertPosition(sessions.retrieve(f.user), 51, 10);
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
        assertPosition(restored, 50, 10);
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

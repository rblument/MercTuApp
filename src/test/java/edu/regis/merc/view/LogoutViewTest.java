package edu.regis.merc.view;

import edu.regis.merc.model.Account;
import edu.regis.merc.model.RepresentationKind;
import edu.regis.merc.model.Student;
import edu.regis.merc.model.TutoringSession;
import edu.regis.merc.svc.ClientRequest;
import edu.regis.merc.svc.ServerRequestType;
import edu.regis.merc.svc.TutorReply;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.swing.SwingUtilities;
import javax.swing.JTextArea;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LogoutViewTest {
    private final AtomicReference<String> error = new AtomicReference<>();
    private final AtomicBoolean returnedToSignIn = new AtomicBoolean();
    private final AtomicBoolean exited = new AtomicBoolean();
    private final AtomicBoolean allowOfflineExit = new AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicInteger exitPrompts = new java.util.concurrent.atomic.AtomicInteger();

    private TutoringSessionView view(Function<ClientRequest, TutorReply> requests) throws Exception {
        AtomicReference<TutoringSessionView> result = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> result.set(new TutoringSessionView(requests, () -> {
            assertTrue(SwingUtilities.isEventDispatchThread());
            returnedToSignIn.set(true);
        }, () -> {
            assertTrue(SwingUtilities.isEventDispatchThread());
            exited.set(true);
        }, error::set, () -> {
            assertTrue(SwingUtilities.isEventDispatchThread());
            exitPrompts.incrementAndGet();
            return allowOfflineExit.get();
        })));
        TutoringSession saved = new TutoringSession(new Student(new Account("student@example.com")));
        saved.setSecurityToken("current-token");
        // Set only the session under test, avoiding unrelated problem rendering and windows.
        java.lang.reflect.Field model = TutoringSessionView.class.getDeclaredField("model");
        model.setAccessible(true);
        SwingUtilities.invokeAndWait(() -> {
            try { model.set(result.get(), saved); } catch (IllegalAccessException ex) { throw new AssertionError(ex); }
        });
        return result.get();
    }

    @Test void lostSubmissionReplyRequiresSignInEvenAfterFailedLogout() throws Exception {
        assertRecoveryAfterUnconfirmedSubmit(TutorReply.connectionFailure());
    }

    @Test void nullSubmissionReplyRequiresSignInEvenAfterFailedLogout() throws Exception {
        assertRecoveryAfterUnconfirmedSubmit(null);
    }

    private void assertRecoveryAfterUnconfirmedSubmit(TutorReply unconfirmed) throws Exception {
        AtomicInteger submissions = new AtomicInteger();
        AtomicInteger logouts = new AtomicInteger();
        TutoringSessionView view = view(request -> {
            if (request.getRequestType() == ServerRequestType.COMPLETED_STEP) {
                submissions.incrementAndGet();
                return unconfirmed;
            }
            assertEquals(ServerRequestType.LOGOUT, request.getRequestType());
            return logouts.incrementAndGet() == 1 ? new TutorReply(":ERR") : new TutorReply("LoggedOut");
        });
        TutoringSession original = sessionAt(50, "original-token");
        AtomicReference<TutoringSession> owner = new AtomicReference<>();
        var select = TutoringSessionView.class.getDeclaredMethod("recordSelection", RepresentationKind.class, int.class);
        select.setAccessible(true);
        SwingUtilities.invokeAndWait(() -> {
            view.setSessionListener(owner::set);
            view.setModel(original);
            try {
                select.invoke(view, RepresentationKind.LAMBDA_CALCULUS, 101);
            } catch (ReflectiveOperationException ex) {
                throw new AssertionError(ex);
            }
            button(view, "Submit").doClick(0);
            assertSame(original, view.getModel());
            assertSame(original, owner.get());
            assertFalse(original.currentTask().currentStep().isCompleted());
            assertRecoveryState(view);
            // Invoke the action listeners directly so disabled buttons cannot hide a missing recovery guard.
            for (String label : new String[] {"Submit", "Hint", "Show Answer"}) {
                var action = button(view, label);
                for (var listener : action.getActionListeners()) {
                    listener.actionPerformed(new java.awt.event.ActionEvent(action,
                            java.awt.event.ActionEvent.ACTION_PERFORMED, label));
                }
            }
            assertEquals(1, submissions.get());
            button(view, "Logout").doClick(0);
        });

        await(() -> error.get() != null && button(view, "Logout").isEnabled());
        SwingUtilities.invokeAndWait(() -> {
            assertSame(original, view.getModel());
            assertRecoveryState(view);
            TutorReply allowance = new TutorReply("Incorrect");
            allowance.setRemainingAllowance(2);
            view.applyAllowance(allowance, false);
            view.applyAllowance(allowance, true);
            assertEquals(2, original.currentTask().currentStep().getAttemptsRemaining());
            assertEquals(2, original.currentTask().currentStep().getHintsRemaining());
            assertRecoveryState(view);
            button(view, "Logout").doClick(0);
        });
        await(returnedToSignIn::get);
        SwingUtilities.invokeAndWait(() -> {
            assertNull(view.getModel());
            TutoringSession restored = sessionAt(51, "rotated-token");
            restored.currentTask().currentStep().setAttemptsRemaining(0);
            restored.currentTask().currentStep().setHintsRemaining(1);
            view.setModel(restored);
            assertSame(restored, owner.get());
            assertEquals(restored.getCurrentInstructions() + "\n\nNo attempts remain for this step. Choose Show Answer.",
                    instructions(view).getText());
            assertFalse(button(view, "Submit").isEnabled());
            for (String label : new String[] {"Hint", "Show Answer", "Logout"}) {
                assertTrue(button(view, label).isEnabled(), label);
            }
        });
        assertEquals(1, submissions.get());
        assertEquals(2, logouts.get());
    }

    @Test void multipleChoiceSubmitSendsTheChoiceAndItsStepOccurrence() throws Exception {
        AtomicReference<edu.regis.merc.svc.StudentPayload> sent = new AtomicReference<>();
        TutoringSessionView view = view(request -> {
            assertEquals(ServerRequestType.COMPLETED_STEP, request.getRequestType());
            sent.set(new com.google.gson.Gson().fromJson(request.getData(), edu.regis.merc.svc.StudentPayload.class));
            return TutorReply.connectionFailure(); // Ends the submit without a dialog.
        });
        TutoringSession session = sessionAt(57, "current-token");
        edu.regis.merc.model.Step question = session.currentTask().currentStep().getStep();
        question.setStudentAction(edu.regis.merc.model.StudentActionKind.MULTIPLE_CHOICE);
        for (int id : new int[] {570, 571}) {
            edu.regis.merc.model.StepChoice choice = new edu.regis.merc.model.StepChoice(id);
            choice.setText("Choice " + id);
            question.addChoice(choice);
        }
        SwingUtilities.invokeAndWait(() -> {
            view.setModel(session);
            choiceView(view).select(571);
            button(view, "Submit").doClick(0);
        });

        assertNotNull(sent.get(), "The answer was not submitted");
        assertEquals(57, sent.get().getStepId());
        assertEquals(557, sent.get().getPendingStepId(), "The server rejects a submit without its step occurrence");
        assertEquals(571, sent.get().getSelectedChoiceId());
        assertNull(sent.get().getRepresentation());
        assertNull(sent.get().getSelectedComponentId());
    }

    private MultipleChoiceView choiceView(java.awt.Container container) {
        for (java.awt.Component child : container.getComponents()) {
            if (child instanceof MultipleChoiceView found) return found;
            if (child instanceof java.awt.Container nested) {
                MultipleChoiceView found = choiceView(nested);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void assertRecoveryState(TutoringSessionView view) {
        for (String label : new String[] {"Submit", "Hint", "Show Answer"}) {
            assertFalse(button(view, label).isEnabled(), label);
        }
        assertTrue(button(view, "Logout").isEnabled());
        assertEquals("The server may have saved your progress. Restore the connection, then log out "
                + "and sign in again to load your saved position.\n\n" + view.getModel().getCurrentInstructions(),
                instructions(view).getText());
    }

    private JTextArea instructions(java.awt.Container container) {
        for (java.awt.Component child : container.getComponents()) {
            if (child instanceof InstructionPanel) continue; // The lesson column's text areas aren't the instructions.
            if (child instanceof JTextArea area) return area;
            if (child instanceof java.awt.Container nested) {
                JTextArea area = instructions(nested);
                if (area != null) return area;
            }
        }
        return null;
    }

    @Test void logoutRunsOffEdtAndClearsSessionOnlyAfterConfirmation() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<ClientRequest> sent = new AtomicReference<>();
        AtomicReference<Thread> requestThread = new AtomicReference<>();
        TutoringSessionView view = view(request -> {
            assertFalse(SwingUtilities.isEventDispatchThread());
            requestThread.set(Thread.currentThread());
            sent.set(request);
            started.countDown();
            try { assertTrue(release.await(3, TimeUnit.SECONDS)); } catch (InterruptedException ex) { throw new AssertionError(ex); }
            return new TutorReply("LoggedOut");
        });
        SwingUtilities.invokeAndWait(view::logout);
        try {
            assertTrue(started.await(3, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                assertNotNull(view.getModel());
                assertEquals("current-token", view.getModel().getSecurityToken());
                assertFalse(returnedToSignIn.get());
            });
        } finally { release.countDown(); }
        await(returnedToSignIn::get);
        requestThread.get().join(1000);
        assertTrue(requestThread.get().isDaemon());
        assertFalse(requestThread.get().isAlive(), "Completed logout must not leave an idle request thread");
        SwingUtilities.invokeAndWait(() -> assertNull(view.getModel()));
        assertEquals(ServerRequestType.LOGOUT, sent.get().getRequestType());
        assertEquals("student@example.com", sent.get().getUserId());
        assertEquals("current-token", sent.get().getSecurityToken());
        assertNull(error.get());
        assertFalse(exited.get(), "Logout must not exit the application");
    }

    @Test void invalidTokenClearsLocalSessionAndReturnsToSignIn() throws Exception {
        TutoringSessionView view = view(request -> new TutorReply("InvalidToken"));
        SwingUtilities.invokeAndWait(view::logout);
        await(returnedToSignIn::get);
        SwingUtilities.invokeAndWait(() -> assertNull(view.getModel()));
        assertNull(error.get());
    }

    @Test void replacingModelDuringLogoutPreservesNewSessionAndReleasesBusyState() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        TutoringSessionView view = view(request -> {
            started.countDown();
            try {
                assertTrue(release.await(3, TimeUnit.SECONDS));
            } catch (InterruptedException ex) {
                throw new AssertionError(ex);
            }
            return new TutorReply("InvalidToken");
        });
        TutoringSession newer = new TutoringSession(new Student(new Account("student@example.com")));
        newer.setSecurityToken("new-token");
        newer.setProblem(new edu.regis.merc.model.Problem(1));
        SwingUtilities.invokeAndWait(view::logout);
        try {
            assertTrue(started.await(3, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> view.setModel(newer));
        } finally {
            release.countDown();
        }
        await(() -> button(view, "Logout").isEnabled());
        SwingUtilities.invokeAndWait(() -> {
            assertSame(newer, view.getModel());
            assertEquals("new-token", newer.getSecurityToken());
            assertTrue(button(view, "Close").isEnabled());
        });
        assertFalse(returnedToSignIn.get());
        assertNull(error.get());
    }

    @Test void nullModelClearsSessionAndNotifiesListener() throws Exception {
        TutoringSessionView view = view(request -> new TutorReply("LoggedOut"));
        SwingUtilities.invokeAndWait(() -> {
            AtomicReference<TutoringSession> owner = new AtomicReference<>(view.getModel());
            view.setSessionListener(owner::set);
            view.setModel(null);
            assertNull(view.getModel());
            assertNull(owner.get());
        });
    }

    @Test void connectionFailureKeepsSessionAndAllowsRetry() throws Exception {
        java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        TutoringSessionView view = view(request -> {
            if (attempts.incrementAndGet() == 1) throw new IllegalStateException("private transport detail");
            return new TutorReply("LoggedOut");
        });
        SwingUtilities.invokeAndWait(view::logout);
        await(() -> error.get() != null);
        assertFalse(error.get().contains("private"));
        SwingUtilities.invokeAndWait(() -> assertNotNull(view.getModel()));
        assertFalse(returnedToSignIn.get());
        SwingUtilities.invokeAndWait(view::logout);
        await(returnedToSignIn::get);
        assertEquals(2, attempts.get());
    }

    @Test void closeAndWindowXRevokeBeforeExitWithoutShowingSignIn() throws Exception {
        for (boolean windowX : new boolean[] {false, true}) {
            exited.set(false);
            AtomicReference<ClientRequest> sent = new AtomicReference<>();
            TutoringSessionView view = view(request -> {
                assertFalse(exited.get(), "Application exited before revocation");
                assertFalse(SwingUtilities.isEventDispatchThread());
                sent.set(request);
                return new TutorReply("LoggedOut");
            });
            SwingUtilities.invokeAndWait(() -> {
                if (windowX) TutoringSessionView.closeListener(view::closeSession).windowClosing(null);
                else view.closeSession();
            });
            await(exited::get);
            assertEquals(ServerRequestType.LOGOUT, sent.get().getRequestType());
            SwingUtilities.invokeAndWait(() -> assertNull(view.getModel()));
            assertFalse(returnedToSignIn.get());
        }
    }

    @Test void closeWithoutActiveSessionExitsWithoutNetwork() throws Exception {
        AtomicReference<TutoringSessionView> result = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            TutoringSessionView view = new TutoringSessionView(request -> { throw new AssertionError("No session to revoke"); },
                    () -> returnedToSignIn.set(true), () -> exited.set(true), error::set, () -> false);
            result.set(view);
            view.closeSession();
        });
        assertTrue(exited.get());
        assertFalse(returnedToSignIn.get());
        assertNull(result.get().getModel());
    }

    @Test void failedCloseRetainsSessionAndCanBeRetriedOrCancelled() throws Exception {
        java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        TutoringSessionView view = view(request -> new TutorReply(attempts.incrementAndGet() == 1 ? ":ERR" : "LoggedOut"));
        SwingUtilities.invokeAndWait(view::closeSession);
        await(() -> error.get() != null);
        assertFalse(exited.get());
        assertEquals(0, exitPrompts.get());
        SwingUtilities.invokeAndWait(() -> {
            assertNotNull(view.getModel());
            assertEquals("current-token", view.getModel().getSecurityToken());
            assertTrue(button(view, "Close").isEnabled());
            assertTrue(button(view, "Logout").isEnabled());
        });
        // Dismissing the error leaves the application open. A later Close retries the operation.
        SwingUtilities.invokeAndWait(view::closeSession);
        await(exited::get);
        assertEquals(2, attempts.get());
    }

    @Test void offlineCloseCanBeDeclinedAndWindowXCanConfirmExit() throws Exception {
        TutoringSessionView view = view(request -> TutorReply.connectionFailure());
        SwingUtilities.invokeAndWait(view::closeSession);
        await(() -> exitPrompts.get() == 1);
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(exited.get());
            assertEquals("current-token", view.getModel().getSecurityToken());
            assertTrue(button(view, "Close").isEnabled());
            allowOfflineExit.set(true);
            TutoringSessionView.closeListener(view::closeSession).windowClosing(null);
        });
        await(exited::get);
        assertEquals(2, exitPrompts.get());
        assertFalse(returnedToSignIn.get());
        assertNull(error.get());
        SwingUtilities.invokeAndWait(() -> assertNull(view.getModel()));
    }

    @Test void closeAndWindowXCannotInterruptOrDuplicatePendingLogout() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        TutoringSessionView view = view(request -> {
            attempts.incrementAndGet();
            started.countDown();
            try { assertTrue(release.await(3, TimeUnit.SECONDS)); } catch (InterruptedException ex) { throw new AssertionError(ex); }
            return new TutorReply("LoggedOut");
        });
        SwingUtilities.invokeAndWait(view::logout);
        try {
            assertTrue(started.await(3, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                assertFalse(button(view, "Close").isEnabled());
                assertFalse(button(view, "Logout").isEnabled());
                view.logout();
                view.closeSession();
                TutoringSessionView.closeListener(view::closeSession).windowClosing(null);
                assertNotNull(view.getModel());
                assertFalse(exited.get());
            });
        } finally { release.countDown(); }
        await(returnedToSignIn::get);
        assertEquals(1, attempts.get());
        assertFalse(exited.get());
    }

    @Test void serverProgressUpdatesDisplayedAndOwningSessionsBeforeLogout() throws Exception {
        assertServerProgressApplied(false);
    }

    @Test void answerRevealAppliesServerPositionAndErrorsKeepCurrentSession() throws Exception {
        assertServerProgressApplied(true);
    }

    private void assertServerProgressApplied(boolean reveal) throws Exception {
        AtomicReference<ClientRequest> sent = new AtomicReference<>();
        TutoringSessionView view = view(request -> {
            sent.set(request);
            return new TutorReply("LoggedOut");
        });
        AtomicReference<TutoringSession> owner = new AtomicReference<>();
        com.google.gson.Gson gson = edu.regis.merc.view.act.SignInAction.createSessionGson();
        String[] statuses = {"Success", "TaskComplete", "ProblemComplete", "UnitComplete"};
        for (int i = 0; i < statuses.length; i++) {
            int stepId = 51 + i;
            TutoringSession returned = sessionAt(stepId, "server-token");
            returned.currentTask().currentStep().setIsCompleted(i == statuses.length - 1);
            boolean restoredExhausted = i == 1;
            if (restoredExhausted) {
                returned.currentTask().currentStep().setAttemptsRemaining(0);
                returned.currentTask().currentStep().setHintsRemaining(1);
            }
            TutorReply reply = new TutorReply(statuses[i], gson.toJson(returned));
            boolean checkAllowances = i == 0;
            SwingUtilities.invokeAndWait(() -> {
                view.setSessionListener(owner::set);
                if (reveal) {
                    TutoringSession previous = view.getModel();
                    assertFalse(view.applyAnswerReveal(new TutorReply(":ERR", "Progress was not saved."),
                            message -> fail("An unsuccessful reveal must not display an answer")));
                    assertSame(previous, view.getModel());
                    reply.setRevealedAnswerId(101);
                    java.util.List<String> messages = new java.util.ArrayList<>();
                    assertTrue(view.applyAnswerReveal(reply, message -> {
                        assertSame(previous, view.getModel());
                        messages.add(message);
                    }));
                    assertEquals(1, messages.size());
                    assertTrue(messages.get(0).startsWith("The correct component ID is: 101."));
                } else {
                    view.applySession(reply);
                }
                assertSame(view.getModel(), owner.get());
                assertEquals(stepId, owner.get().currentTask().currentStep().getStep().getId());
                assertEquals("server-token", owner.get().getSecurityToken());
                assertEquals(returned.currentTask().currentStep().isCompleted(),
                        owner.get().currentTask().currentStep().isCompleted());
                assertEquals(!restoredExhausted && !returned.currentTask().currentStep().isCompleted(),
                        button(view, "Submit").isEnabled());
                String expectedInstructions = returned.getCurrentInstructions();
                if (restoredExhausted) {
                    expectedInstructions += "\n\nNo attempts remain for this step. Choose Show Answer.";
                }
                assertEquals(expectedInstructions, instructions(view).getText());
                if (restoredExhausted) {
                    assertFalse(button(view, "Submit").isEnabled());
                    assertTrue(button(view, "Show Answer").isEnabled());
                    assertTrue(button(view, "Hint").isEnabled());
                }
                if (checkAllowances) {
                    TutorReply attempts = new TutorReply("AttemptsExceeded");
                    attempts.setRemainingAllowance(0);
                    view.applyAllowance(attempts, false);
                    assertFalse(button(view, "Submit").isEnabled());
                    assertTrue(button(view, "Show Answer").isEnabled());
                    assertTrue(button(view, "Hint").isEnabled());
                    TutorReply hints = new TutorReply("Hint");
                    hints.setRemainingAllowance(0);
                    view.applyAllowance(hints, true);
                    assertFalse(button(view, "Hint").isEnabled());
                }
            });
        }
        SwingUtilities.invokeAndWait(view::logout);
        await(returnedToSignIn::get);
        assertEquals("server-token", sent.get().getSecurityToken());
        assertFalse(exited.get());
    }

    private TutoringSession sessionAt(int stepId, String token) {
        TutoringSession session = new TutoringSession(new Student(new Account("student@example.com")));
        session.setSecurityToken(token);
        edu.regis.merc.model.Problem problem = new edu.regis.merc.model.Problem(1);
        edu.regis.merc.model.Task task = new edu.regis.merc.model.Task(11);
        edu.regis.merc.model.Step step = new edu.regis.merc.model.Step(stepId);
        step.setPrompt("Question " + stepId);
        task.addStep(step);
        problem.addTask(task);
        session.setProblem(problem);
        edu.regis.merc.model.PendingTask pending = new edu.regis.merc.model.PendingTask(task);
        pending.setCurrentStep(new edu.regis.merc.model.PendingStep(500 + stepId, step));
        session.addTask(pending);
        return session;
    }

    private javax.swing.JButton button(java.awt.Container container, String text) {
        for (java.awt.Component child : container.getComponents()) {
            if (child instanceof javax.swing.JButton button && text.equals(button.getText())) return button;
            if (child instanceof java.awt.Container nested) {
                javax.swing.JButton found = button(nested, text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < deadline) {
            AtomicBoolean done = new AtomicBoolean();
            SwingUtilities.invokeAndWait(() -> done.set(condition.getAsBoolean()));
            if (done.get()) return;
            Thread.sleep(10);
        }
        fail("Timed out waiting for logout response");
    }
}

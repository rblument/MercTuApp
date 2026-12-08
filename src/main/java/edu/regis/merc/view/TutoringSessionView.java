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
package edu.regis.merc.view;

import edu.regis.merc.MercApp;
import edu.regis.merc.model.LCExpression;
import edu.regis.merc.model.PendingStep;
import edu.regis.merc.model.PendingTask;
import edu.regis.merc.model.RepresentationKind;
import edu.regis.merc.model.Step;
import edu.regis.merc.model.StepChoice;
import edu.regis.merc.model.Task;
import edu.regis.merc.model.TutoringSession;

import edu.regis.merc.svc.ClientRequest;
import edu.regis.merc.svc.ServerRequestType;
import edu.regis.merc.svc.StudentPayload;
import edu.regis.merc.svc.SvcFacade;
import edu.regis.merc.svc.TutorReply;

import java.awt.*;
import javax.swing.*;

import com.google.gson.Gson;
import edu.regis.merc.view.act.SignInAction;

/**
 * Displays a tutoring session that allows a student to practice.
 *
 * The "Do One" view that allows either a student to select a task to practice
 * or the tutor selects a task based on the current student model.
 *
 * Various aspects of the tutoring session are displayed in the child components
 * of this view.
 *
 * @author rickb
 */
public class TutoringSessionView extends GPanel {
    private TutorView tutorView;
    private TuringMachineView turingMachineView;
    private MuRecView muRecView;
    private LambdaCalcView lambdaCalcView;

    /**
     * The background lesson for the current task, in a full-height column on
     * the left of the models.
     */
    private InstructionPanel instructionPanel;

    /**
     * The answers offered on a multiple choice step, under the tutor's prompt.
     * Hidden on selection steps.
     */
    private MultipleChoiceView choiceView;

    /**
     * The width the lesson column starts at.
     */
    private static final int LESSON_COLUMN_WIDTH = 340;

    /**
     * The share of any extra width the lesson column takes when the window
     * grows; the models take the rest.
     */
    private static final double LESSON_RESIZE_WEIGHT = 0.3;

    // Horizontal split (lesson | everything else)
    private JSplitPane lessonSplit;

    private JButton showAnswerButton;

    // Horizontal split (MuRec | LambdaCalc)
    private JSplitPane bottomSplit;

    // Vertical split (Mu/Lambda over Merc Tutor panel)
    private JSplitPane bottomVerticalSplit;

    // Main vertical split (TuringMachine over bottomVerticalSplit)
    private JSplitPane mainSplit;

    /**
     * Universal button for returning to the dashboard.
     */
    private JButton dashboardButton;

    /*
     * Universal button for logging off.
     */
    private JButton logoutButton;
    /**
     * The tutoring session model displayed in this view.
     */

    private TutoringSession model;

    /**
     * The scroll pane for the step selector view
     */
    private JScrollPane scrollPane;

    /**
     * The container for the StepView
     */
    private JPanel stepViewContainer;

    /**
     * The Split Pane to split step and main view panes
     */
    private JSplitPane splitPane;

    /**
     * Add panel for the dashboard button
     */
    private JPanel dashboardPanel;

    // New Merc Tutor panel + buttons
    private JPanel mercTutorPanel;
    private JButton hintButton;
    private JButton submitButton;
    private JButton closeButton;

    /**
     * Converts request payloads to JSon.
     */
    private final Gson gson = SignInAction.createSessionGson();

    /**
     * The representation the student most recently selected a component in, or
     * null if nothing is selected.
     *
     * Held here rather than read back from the panels at submit time. The
     * panels release each other on selection, so recording the selection as it
     * happens means there is only ever one.
     */
    private RepresentationKind selectedRepresentation = null;

    /**
     * The id of the selected component, unique only within
     * selectedRepresentation.
     */
    private int selectedComponentId = -1;

    /**
     * Initialize this view including creating and laying out its child components.
     */
    private static final String RECOVERY_GUIDANCE = "The server may have saved your progress. Restore the connection, "
            + "then log out and sign in again to load your saved position.";
    private final java.util.function.Function<ClientRequest, TutorReply> tutorRequests;
    private final Runnable loggedOut;
    private final Runnable closed;
    private boolean cleanupPending;
    private boolean awaitingSessionRestore;
    private java.util.function.Consumer<TutoringSession> sessionListener = session -> { };
    private final java.util.function.Consumer<String> logoutError;
    private final java.util.function.BooleanSupplier confirmOfflineExit;

    public TutoringSessionView() {
        this(request -> SvcFacade.instance().tutorRequest(request), () -> SplashFrame.instance().logout(),
                () -> { SplashFrame.instance().clearSession(); MercApp.shutdown(); },
                message -> JOptionPane.showMessageDialog(null, message, "Session cleanup", JOptionPane.ERROR_MESSAGE),
                () -> MainFrame.instance().confirmOfflineExit());
    }

    TutoringSessionView(java.util.function.Function<ClientRequest, TutorReply> requests, Runnable loggedOut,
            Runnable closed, java.util.function.Consumer<String> error,
            java.util.function.BooleanSupplier confirmOfflineExit) {
        this.tutorRequests = requests;
        this.loggedOut = loggedOut;
        this.closed = closed;
        this.logoutError = error;
        this.confirmOfflineExit = confirmOfflineExit;
        initCoreViews();
        initMercTutorPanel();
        initSplits();
        layoutComponents();
    }

    /** Keep the owning frame synchronized when a server response replaces the session. */
    void setSessionListener(java.util.function.Consumer<TutoringSession> listener) {
        sessionListener = listener;
    }

    /** Apply the persisted server session rather than independently advancing a local copy. */
    void applySession(TutorReply reply) {
        setModel(gson.fromJson(reply.getData(), TutoringSession.class));
    }

    /** Apply only a confirmed reveal with a saved server position. */
    boolean applyAnswerReveal(TutorReply reply, java.util.function.Consumer<String> showAnswer) {
        if (reply == null || reply.getRevealedAnswerId() == null) return false;
        switch (reply.getStatus()) {
            case "Success", "TaskComplete", "ProblemComplete", "UnitComplete":
                TutoringSession updated = gson.fromJson(reply.getData(), TutoringSession.class);
                if (updated == null) return false;
                String outcome = switch (reply.getStatus()) {
                    case "TaskComplete" -> "Moving to the next task.";
                    case "ProblemComplete" -> "Moving to the next problem.";
                    case "UnitComplete" -> "You have reached the end of this unit.";
                    default -> "Moving to the next step.";
                };
                TutoringSession previous = model;
                showAnswer.accept(revealedAnswer(reply.getRevealedAnswerId()) + "\n" + outcome);
                if (model == previous) setModel(updated);
                return true;
            default:
                return false;
        }
    }

    /**
     * Describe the answer Show Answer revealed for the step on screen: the
     * correct choice's text on a multiple choice step, otherwise the id of
     * the component the selection step expected.
     *
     * @param answerId the id the server revealed
     * @return the sentence that tells the student the answer
     */
    private String revealedAnswer(int answerId) {
        PendingStep current = currentStepOf(model);
        Step step = current == null ? null : current.getStep();

        if (step != null && step.isMultipleChoice()) {
            StepChoice choice = step.findChoiceById(answerId);
            if (choice != null) {
                return "The correct answer is: " + choice.getText();
            }
        }
        return "The correct component ID is: " + answerId + ".";
    }

    /**
     * Return the step the given session is on.
     *
     * @param session a session, possibly null or with no tasks
     * @return its current step, or null if it has none
     */
    private static PendingStep currentStepOf(TutoringSession session) {
        if (session == null || session.getTasks() == null || session.getTasks().isEmpty()) {
            return null;
        }
        PendingTask task = session.currentTask();
        return task == null ? null : task.currentStep();
    }

    /**
     * Whether the step on screen is answered by picking a choice rather than
     * by selecting a model component.
     */
    private boolean isMultipleChoiceStep() {
        PendingStep current = currentStepOf(model);
        return current != null && current.getStep() != null && current.getStep().isMultipleChoice();
    }

    /**
     * Show the current task's lesson as it stands on the current step, and the
     * step's choices if it is a multiple choice step.
     */
    private void showLessonAndChoices() {
        PendingStep current = currentStepOf(model);
        Step step = current == null ? null : current.getStep();
        Task task = current == null ? null : model.currentTask().getTask();

        instructionPanel.showLesson(task, step == null ? 0 : step.getSequenceIndex());
        choiceView.showChoices(step != null && step.isMultipleChoice() ? step.getChoices() : null);
    }

    /** Return the model currently displayed in this view. */
    public TutoringSession getModel() {
        return model;
    }

    /**
     * Display the given model in this view.
     *
     * @param model a TutoringSession.
     */
    public void setModel(TutoringSession model) {
        if (model == null || this.model == null
                || !java.util.Objects.equals(this.model.getSecurityToken(), model.getSecurityToken())) {
            awaitingSessionRestore = false;
        }
        this.model = model;
        sessionListener.accept(model);
        refreshTutoringButtons();

        // Re-rendering the panels clears their own selections, so the
        // selection recorded here has to go too. Otherwise a selection made
        // for the previous step would still be submitted against this one.
        selectedRepresentation = null;
        selectedComponentId = -1;

        // Also clears the choices, so a choice picked on the previous step is
        // never submitted against this one.
        showLessonAndChoices();

        if (model == null) return;

        // update the lambda view
        if (model.getProblem() != null) {
            lambdaCalcView.setModel(model.getProblem().getExpression());

            muRecView.setModel(model.getProblem().getMuFunction());
        }

        // update the tutor view with instructions from session
        updateTutorInstructions();

        // update turing machien view
        turingMachineView.setModel(model);
    }

    private void updateTutorInstructions() {
        String instructions = model.getCurrentInstructions();
        PendingStep current = currentStep();
        if (awaitingSessionRestore) {
            instructions = RECOVERY_GUIDANCE + "\n\n" + instructions;
        } else if (current != null && !current.isCompleted() && Integer.valueOf(0).equals(current.getAttemptsRemaining())) {
            instructions += "\n\nNo attempts remain for this step. Choose Show Answer.";
        }
        tutorView.setInstructions(instructions);
    }

    private void initCoreViews() {
        turingMachineView = new TuringMachineView();
        muRecView = new MuRecView();
        lambdaCalcView = new LambdaCalcView();

        instructionPanel = new InstructionPanel();
        // A split pane starts each side at its preferred size, and the wrapped
        // lesson text would otherwise ask for as much width as it is long.
        instructionPanel.setPreferredSize(
                new Dimension(LESSON_COLUMN_WIDTH, instructionPanel.getPreferredSize().height));

        // A step is answered with one component in one representation, so
        // selecting in either panel releases the other and records what was
        // chosen. clearSelection does not notify a listener, so this does not
        // recurse. A third selectable panel has to be registered here too,
        // and until it is its selections are simply never reported.
        lambdaCalcView.setSelectionListener((representation, componentId) -> {
            muRecView.clearSelection();
            recordSelection(representation, componentId);
        });

        muRecView.setSelectionListener((representation, componentId) -> {
            lambdaCalcView.clearSelection();
            recordSelection(representation, componentId);
        });
    }

    /**
     * Remember the component a student selected, so that submitting does not
     * have to ask each panel in turn which one holds a selection.
     *
     * @param representation the panel the selection was made in
     * @param componentId the id of the component within that representation
     */
    private void recordSelection(RepresentationKind representation, int componentId) {
        this.selectedRepresentation = representation;
        this.selectedComponentId = componentId;
    }

    private void initMercTutorPanel() {

        tutorView = new TutorView();

        choiceView = new MultipleChoiceView();
        tutorView.setAnswerArea(choiceView);

        mercTutorPanel = new JPanel(new BorderLayout());
        mercTutorPanel.add(tutorView, BorderLayout.CENTER);

        hintButton = new JButton("Hint");
        submitButton = new JButton("Submit");
        showAnswerButton = new JButton("Show Answer");
        closeButton = new JButton("Close");
        logoutButton = new JButton("Logout");
        logoutButton.addActionListener(e -> logout());

        Dimension p1 = hintButton.getPreferredSize();
        Dimension p2 = submitButton.getPreferredSize();
        Dimension p3 = showAnswerButton.getPreferredSize();
        int w = Math.max(Math.max(p1.width, p2.width), p3.width) + 10;
        int h = Math.max(Math.max(p1.height, p2.height), p3.height);
        Dimension uniform = new Dimension(w, h);

        for (JButton b : new JButton[] { hintButton, submitButton, showAnswerButton, logoutButton, closeButton }) {
            b.setPreferredSize(uniform);
            b.setMinimumSize(uniform);
            b.setMaximumSize(uniform);
            b.setAlignmentX(Component.CENTER_ALIGNMENT);
        }

        JPanel buttonColumn = new JPanel();
        buttonColumn.setLayout(new BoxLayout(buttonColumn, BoxLayout.Y_AXIS));
        buttonColumn.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 12));
        buttonColumn.add(Box.createVerticalGlue());
        buttonColumn.add(hintButton);
        buttonColumn.add(Box.createVerticalStrut(12));
        buttonColumn.add(showAnswerButton);
        buttonColumn.add(Box.createVerticalStrut(12));
        buttonColumn.add(submitButton);
        buttonColumn.add(Box.createVerticalStrut(12));
        buttonColumn.add(logoutButton);
        buttonColumn.add(Box.createVerticalStrut(12));
        buttonColumn.add(closeButton);
        buttonColumn.add(Box.createVerticalGlue());

        mercTutorPanel.add(buttonColumn, BorderLayout.EAST);
        closeButton.addActionListener(e -> MainFrame.instance().requestClose());

        submitButton.addActionListener(e -> {
            PendingStep step = currentStep();
            if (!isTutoringActive(step) || Integer.valueOf(0).equals(step.getAttemptsRemaining())) return;

            // A multiple choice step is answered with the picked choice; any
            // other step with the component selected in a model, as before.
            boolean multipleChoice = isMultipleChoiceStep();
            Integer selectedChoiceId = multipleChoice ? choiceView.getSelectedChoiceId() : null;

            if (multipleChoice ? selectedChoiceId != null : selectedRepresentation != null) {
                System.out.println(multipleChoice
                        ? "Submitting choice ID: " + selectedChoiceId
                        : "Submitting answer for ID: " + selectedComponentId + " in " + selectedRepresentation.name());

                ClientRequest request = new ClientRequest(ServerRequestType.COMPLETED_STEP);
                request.setUserId(model.getStudent().getAccount().getUserId());
                request.setSecurityToken(model.getSecurityToken());

                int currentStepId = model.currentTask().currentStep().getStep().getId();

                StudentPayload payload = new StudentPayload(currentStepId);
                payload.setPendingStepId(step.getId());
                if (multipleChoice) {
                    payload.setSelectedChoiceId(selectedChoiceId);
                } else {
                    payload.setRepresentation(selectedRepresentation);
                    payload.setSelectedComponentId(selectedComponentId);
                }
                request.setData(gson.toJson(payload));

                TutorReply reply = tutorRequests.apply(request);

                if (reply == null || reply.isConnectionFailure()) {
                    awaitingSessionRestore = true;
                    refreshTutoringButtons();
                    updateTutorInstructions();
                    return;
                }

                if ("Success".equals(reply.getStatus())) {
                    JOptionPane.showMessageDialog(this, "Correct! Moving to the next step.", "Correct!",
                            JOptionPane.INFORMATION_MESSAGE);
                    applySession(reply);
                } else if ("TaskComplete".equals(reply.getStatus())
                        || "ProblemComplete".equals(reply.getStatus())) {
                    // The task changed, so advanceStep cannot get us there --
                    // it only moves within a task. Render the session the
                    // server sent instead of advancing our own copy.
                    boolean newProblem = "ProblemComplete".equals(reply.getStatus());

                    JOptionPane.showMessageDialog(this,
                            newProblem
                                    ? "Correct! Moving to the next problem."
                                    : "Correct! Moving to the next task.",
                            "Correct!", JOptionPane.INFORMATION_MESSAGE);

                    applySession(reply);

                } else if ("UnitComplete".equals(reply.getStatus())) {
                    applySession(reply);
                    JOptionPane.showMessageDialog(this, "Correct! You have completed this unit.", "Unit Complete",
                            JOptionPane.INFORMATION_MESSAGE);
                } else if ("Incorrect".equals(reply.getStatus()) || "AttemptsExceeded".equals(reply.getStatus())) {
                    applyAllowance(reply, false);
                    String title = "AttemptsExceeded".equals(reply.getStatus()) ? "Attempt limit reached" : "Incorrect";
                    JOptionPane.showMessageDialog(this, reply.getData(), title, JOptionPane.WARNING_MESSAGE);
                } else {
                    JOptionPane.showMessageDialog(this, "System Error: " + reply.getData(), "Error",
                            JOptionPane.ERROR_MESSAGE);
                }
            } else {
                JOptionPane.showMessageDialog(this,
                        multipleChoice ? "Please choose an answer first." : "Please select a component first.");
            }
        });

        hintButton.addActionListener(e -> {
            PendingStep pStep = currentStep();
            if (!isTutoringActive(pStep) || Integer.valueOf(0).equals(pStep.getHintsRemaining())) return;
            int currentStepId = pStep.getStep().getId();

            StudentPayload payload = new StudentPayload(currentStepId);
            payload.setPendingStepId(pStep.getId());
            String jsonPayload = gson.toJson(payload);

            ClientRequest request = new ClientRequest(ServerRequestType.REQUEST_HINT);
            request.setUserId(model.getStudent().getAccount().getUserId());
            request.setSecurityToken(model.getSecurityToken());
            request.setData(jsonPayload);

            // send it to the server
            TutorReply reply = tutorRequests.apply(request);
            applyAllowance(reply, true);

            // display the hint and advance
            if ("Hint".equals(reply.getStatus())) {

                // append the hint to the instructions
                String baseInstructions = model.getCurrentInstructions();
                tutorView.setInstructions(baseInstructions + "\n\nHINT: " + reply.getData());

            } else {
                JOptionPane.showMessageDialog(this, reply.getData(), "Hint Error", JOptionPane.ERROR_MESSAGE);
            }
        });

        showAnswerButton.addActionListener(e -> {
            PendingStep current = currentStep();
            if (!isTutoringActive(current)) return;
            StudentPayload payload = new StudentPayload(current.getStep().getId());
            payload.setPendingStepId(current.getId());

            ClientRequest request = new ClientRequest(ServerRequestType.MODEL_REQUEST);

            request.setUserId(model.getStudent().getAccount().getUserId());
            request.setSecurityToken(model.getSecurityToken());
            request.setData(gson.toJson(payload));

            TutorReply reply = tutorRequests.apply(request);

            if (!applyAnswerReveal(reply, message -> JOptionPane.showMessageDialog(
                    this, message, "Answer Revealed", JOptionPane.INFORMATION_MESSAGE))) {
                String message = reply == null ? "Could not confirm the answer reveal." : reply.getData();
                JOptionPane.showMessageDialog(this, message, "Error", JOptionPane.ERROR_MESSAGE);
            }
        });
    }

    private void initSplits() {
        bottomSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, muRecView, lambdaCalcView);
        bottomSplit.setResizeWeight(0.5);
        bottomSplit.setContinuousLayout(true);

        bottomVerticalSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, bottomSplit, mercTutorPanel);
        bottomVerticalSplit.setResizeWeight(0.5);
        bottomVerticalSplit.setContinuousLayout(true);

        mainSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, turingMachineView, bottomVerticalSplit);
        mainSplit.setResizeWeight(0.5);
        mainSplit.setContinuousLayout(true);

        lessonSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, instructionPanel, mainSplit);
        lessonSplit.setResizeWeight(LESSON_RESIZE_WEIGHT);
        lessonSplit.setContinuousLayout(true);
    }

    private void layoutComponents() {
        setLayout(new BorderLayout());
        add(lessonSplit, BorderLayout.CENTER);

        SwingUtilities.invokeLater(() -> {
            mainSplit.setDividerLocation(0.5);
            bottomVerticalSplit.setDividerLocation(0.5);
            bottomSplit.setDividerLocation(0.5);
        });
    }

    // Placeholder for future model wiring
    public void refreshSession() {
        revalidate();
        repaint();
    }

    /**
     * Toggles the given button on/off
     * Ensures the GUI updates to display the button's new state
     **/
    public void toggleButton(JButton button) {
        button.setEnabled(!button.isEnabled());
        button.repaint();
        button.revalidate();
    }

    /**
     * A class called by logout Button to logout
     */
    public void logout() {
        endSession(loggedOut, false);
    }

    /** Both application windows route X through the same guarded close request as the buttons. */
    static java.awt.event.WindowAdapter closeListener(Runnable requestClose) {
        return new java.awt.event.WindowAdapter() {
            @Override public void windowClosing(java.awt.event.WindowEvent event) { requestClose.run(); }
        };
    }

    /** Reuse the same authenticated revocation before the final application shutdown. */
    public void closeSession() {
        endSession(closed, true);
    }

    private void endSession(Runnable completed, boolean closing) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> endSession(completed, closing));
            return;
        }
        if (cleanupPending) return;
        if (model == null) {
            if (closing) completed.run();
            return;
        }
        TutoringSession current = model;
        ClientRequest request = new ClientRequest(ServerRequestType.LOGOUT);
        request.setUserId(current.getStudent().getAccount().getUserId());
        request.setSecurityToken(current.getSecurityToken());
        setLogoutBusy(true);
        SwingWorker<TutorReply, Void> worker = new SwingWorker<>() {
            @Override protected TutorReply doInBackground() { return tutorRequests.apply(request); }
            @Override protected void done() {
                try {
                    if (!isCurrentSession()) return;
                    TutorReply reply = get();
                    String status = reply == null ? null : reply.getStatus();
                    boolean signedOut = "LoggedOut".equals(status) || "InvalidToken".equals(status);
                    if (closing && reply != null && reply.isConnectionFailure()) {
                        signedOut = confirmOfflineExit.getAsBoolean();
                        if (!signedOut || !isCurrentSession()) return;
                    }
                    if (signedOut) {
                        current.setSecurityToken("");
                        setModel(null);
                        completed.run();
                    } else {
                        logoutError.accept("Could not confirm sign-out. The application will stay open. You can try again.");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    logoutError.accept("Session cleanup was interrupted. The application will stay open. Please retry.");
                } catch (java.util.concurrent.ExecutionException | RuntimeException ex) {
                    logoutError.accept("Session cleanup could not be confirmed. The application will stay open. Check the connection and retry.");
                } finally {
                    setLogoutBusy(false);
                }
            }

            private boolean isCurrentSession() {
                return model == current
                        && java.util.Objects.equals(request.getSecurityToken(), current.getSecurityToken());
            }
        };
        // A request-owned thread exits after completion; SwingWorker.execute() leaves an idle shared pool under exec:java.
        Thread thread = new Thread(worker, "merc-logout-request");
        thread.setDaemon(true);
        thread.start();
    }

    private void setLogoutBusy(boolean busy) {
        cleanupPending = busy;
        closeButton.setEnabled(!busy);
        logoutButton.setEnabled(!busy);
        refreshTutoringButtons();
    }

    private PendingStep currentStep() {
        return currentStepOf(model);
    }

    void applyAllowance(TutorReply reply, boolean hint) {
        PendingStep step = currentStep();
        if (step == null || reply.getRemainingAllowance() == null) return;
        if (hint) step.setHintsRemaining(reply.getRemainingAllowance());
        else step.setAttemptsRemaining(reply.getRemainingAllowance());
        refreshTutoringButtons();
    }

    private boolean isTutoringActive(PendingStep step) {
        return !cleanupPending && !awaitingSessionRestore && step != null
                && step.getStep() != null && !step.isCompleted();
    }

    private void refreshTutoringButtons() {
        PendingStep step = currentStep();
        boolean active = isTutoringActive(step);
        submitButton.setEnabled(active && !Integer.valueOf(0).equals(step.getAttemptsRemaining()));
        hintButton.setEnabled(active && !Integer.valueOf(0).equals(step.getHintsRemaining()));
        showAnswerButton.setEnabled(active);
    }
}

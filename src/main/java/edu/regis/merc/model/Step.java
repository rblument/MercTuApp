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
package edu.regis.merc.model;

import java.util.ArrayList;
import java.util.List;

/**
 * A user interface gesture/event performed by a student, as part of a Task.
 *
 * Steps in tasks are based on tutoring behaviors in (VanLehn, 2006).
 *
 * As a Step appears within actions/expectations created by an agent,
 * all fields are final so that other malicious agents cannot change them.
 *
 * @author rickb
 */
public class Step extends TitledModel {
    /**
     * The type of this step, which determines the object specified in this
     * step's data along with a potential cont
     */
    //private StepSubType subType;
    private StudentActionKind studentAction;

    /**
     * Which step this is in the parent task.
     */
    protected int sequenceIndex = 1;

    /**
     * A displayable description providing background information for solving
     * the problem presented by the prompt in this step.
     */
    private String context;

    /**
     * A displayable description describing what the student needs to perform
     * in this step.
     */
    private String prompt;

    private ViewConfiguration viewConfiguration;

    /**
     * The hints, if any, associated with this step (in order to be given).
     */
    protected ArrayList<Hint> hints;

    /**
     * The amount of seconds the student can take on this step before the GUI
     * prompts the student concerning their inaction.
     */
    protected Timeout timeout;

    /**
     * The knowledge component outcomes demonstrated/exercised by this step.
     */
    protected ArrayList<Integer> exercisedComponentIds;

    /**
     * A JSon encoded object specified by out step subtype, which provides the
     * contextual environment (information) related to this step.
     */
    private String data;

    /**
     * The answers offered on a multiple choice step, in the order they are
     * listed, or empty on any other kind of step.
     */
    private ArrayList<StepChoice> choices;

    /**
     * Instantiate this step with the given information.
     *
     * @param id
     * @param sequenceId
     * @param subType
     */
    public Step(int id) {
        super(id);

        timeout = null;

        exercisedComponentIds = new ArrayList<>();

        hints = new ArrayList<>();

        choices = new ArrayList<>();

        //this.subType = subType;

    }

    public StudentActionKind getStudentAction() {
        return studentAction;
    }

    public void setStudentAction(StudentActionKind studentAction) {
        this.studentAction = studentAction;
    }

    public String getContext() {
        return context;
    }

    public void setContext(String context) {
        this.context = context;
    }

    public String getPrompt() {
        return prompt;
    }

    public void setPrompt(String prompt) {
        this.prompt = prompt;
    }

    public ViewConfiguration getViewConfiguration() {
        return viewConfiguration;
    }

    public void setViewConfiguration(ViewConfiguration viewConfiguration) {
        this.viewConfiguration = viewConfiguration;
    }

  //  public StepSubType getSubType() {
   //     return subType;
   // }

  //  public void setSubType(StepSubType subType) {
   //     System.out.println("Sub type set: " + subType); // Error checking

   //     this.subType = subType;
   // }

    public ArrayList<Hint> getHints() {
        return hints;
    }

    public Hint findHintById(int id) {
        for (int i = 0; i < hints.size(); i++)
            if (hints.get(i).getId() == id)
                return hints.get(i);

        return null;
    }

    public void setHints(ArrayList<Hint> hints) {
        this.hints = hints;
    }

    public int getSequenceIndex() {
        return sequenceIndex;
    }

    public void setSequenceIndex(int sequenceIndex) {
       this.sequenceIndex = sequenceIndex;
    }

    public Timeout getTimeout() {
        return timeout;
    }

    public void setTimeout(Timeout timeout) {
        this.timeout = timeout;
    }

    public void addHint(Hint hint) {
        System.out.println("Adding hint");
        hints.add(hint);
    }

    public void addExercisedComponentId(int componentId) {
        exercisedComponentIds.add(componentId);
    }

    public ArrayList<Integer> getExercisedComponentIds() {
        return exercisedComponentIds;
    }

    public void setExercisedComponentIds(ArrayList<Integer> componentIds) {
        this.exercisedComponentIds = componentIds;
    }

    public String getData() {
        return data;
    }

    public void setData(String data) {
        this.data = data;
    }

    /**
     * Whether the student answers this step by picking one of its choices,
     * rather than by selecting a component of a computational model.
     *
     * @return true for a multiple choice step
     */
    public boolean isMultipleChoice() {
        return studentAction == StudentActionKind.MULTIPLE_CHOICE;
    }

    /**
     * Return the answers offered on this step, in the order they are listed.
     *
     * Gson builds a Step without running its constructor, so a step read from
     * JSon that carried no choices has a null list; that reads as empty here.
     *
     * @return the choices, empty unless this is a multiple choice step
     */
    public List<StepChoice> getChoices() {
        return choices == null ? List.of() : choices;
    }

    public void setChoices(ArrayList<StepChoice> choices) {
        this.choices = choices;
    }

    public void addChoice(StepChoice choice) {
        if (choices == null) {
            choices = new ArrayList<>();
        }
        choices.add(choice);
    }

    /**
     * Return the choice on this step with the given id.
     *
     * @param choiceId the database id of the choice
     * @return the choice, or null if this step offers no choice with that id
     */
    public StepChoice findChoiceById(int choiceId) {
        for (StepChoice choice : getChoices()) {
            if (choice.getId() == choiceId) {
                return choice;
            }
        }
        return null;
    }

    /**
     * Return the choice that answers this step. Only meaningful on the
     * server: correctness is transient, so on the client this is always null.
     *
     * @return the first correct choice, or null if none is marked correct
     */
    public StepChoice correctChoice() {
        for (StepChoice choice : getChoices()) {
            if (choice.isCorrect()) {
                return choice;
            }
        }
        return null;
    }
}


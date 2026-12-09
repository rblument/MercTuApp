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

/**
 * One of the answers a student can pick on a multiple choice step.
 *
 * <p>Whether a choice is correct, and the feedback given for picking it, are
 * transient: Gson leaves them out, so they stay on the server when the
 * session is sent to the client. The client only learns which choice was
 * right when the student asks to be shown the answer, and that arrives as the
 * choice's id.
 *
 * @author AndrewBazen
 */
public class StepChoice extends Model {

    /**
     * The order this choice is listed in on its step.
     */
    private int sequenceIndex;

    /**
     * The answer text shown to the student.
     */
    private String text = "";

    /**
     * Whether this is the answer the step is looking for. Server only.
     */
    private transient boolean correct;

    /**
     * Shown when the student picks this choice and it is wrong, to say why,
     * or null for the tutor's general "try again" message. Server only.
     */
    private transient String feedback;

    /**
     * Initialize this choice with a default id.
     */
    public StepChoice() {
        this(DEFAULT_ID);
    }

    /**
     * Initialize this choice with the given database id.
     *
     * @param id the database id of this choice
     */
    public StepChoice(int id) {
        super(id);
    }

    public int getSequenceIndex() {
        return sequenceIndex;
    }

    public void setSequenceIndex(int sequenceIndex) {
        this.sequenceIndex = sequenceIndex;
    }

    public String getText() {
        return text;
    }

    public void setText(String text) {
        this.text = text;
    }

    public boolean isCorrect() {
        return correct;
    }

    public void setCorrect(boolean correct) {
        this.correct = correct;
    }

    public String getFeedback() {
        return feedback;
    }

    public void setFeedback(String feedback) {
        this.feedback = feedback;
    }
}

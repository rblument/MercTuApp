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
 * One section of the background lesson that the instruction panel shows
 * beside a task.
 *
 * <p>A task's lesson builds up as the student works through it. Each section
 * first appears on the step whose sequence index is {@code firstStepIndex}
 * and stays visible on every later step, so new material arrives with the
 * question that uses it while earlier material remains on screen to refer
 * back to.
 *
 * @author AndrewBazen
 */
public class LessonSection extends Model {

    /**
     * The heading shown above this section's text.
     */
    private String title = "";

    /**
     * The lesson text itself.
     */
    private String text = "";

    /**
     * The order of this section within its task's lesson.
     */
    private int sequenceIndex;

    /**
     * The sequence index of the step on which this section first appears.
     */
    private int firstStepIndex;

    /**
     * Initialize this section with a default id.
     */
    public LessonSection() {
        this(DEFAULT_ID);
    }

    /**
     * Initialize this section with the given database id.
     *
     * @param id the database id of this section
     */
    public LessonSection(int id) {
        super(id);
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getText() {
        return text;
    }

    public void setText(String text) {
        this.text = text;
    }

    public int getSequenceIndex() {
        return sequenceIndex;
    }

    public void setSequenceIndex(int sequenceIndex) {
        this.sequenceIndex = sequenceIndex;
    }

    public int getFirstStepIndex() {
        return firstStepIndex;
    }

    public void setFirstStepIndex(int firstStepIndex) {
        this.firstStepIndex = firstStepIndex;
    }

    /**
     * Whether this section is on screen while the student is on the given
     * step: from the step it first appears on, onward.
     *
     * @param stepIndex the sequence index of the student's current step
     * @return true if the section has appeared by that step
     */
    public boolean isVisibleAt(int stepIndex) {
        return firstStepIndex <= stepIndex;
    }

    /**
     * Whether this section first appears on the given step, which is what
     * the panel highlights as new.
     *
     * @param stepIndex the sequence index of the student's current step
     * @return true if the section is new on that step
     */
    public boolean isIntroducedAt(int stepIndex) {
        return firstStepIndex == stepIndex;
    }
}

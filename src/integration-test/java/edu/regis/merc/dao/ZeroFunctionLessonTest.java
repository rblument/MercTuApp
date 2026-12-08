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
package edu.regis.merc.dao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import edu.regis.merc.model.LessonSection;
import edu.regis.merc.model.Model;
import edu.regis.merc.model.Problem;
import edu.regis.merc.model.Step;
import edu.regis.merc.model.StepChoice;
import edu.regis.merc.model.Task;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Checks the seeded zero function lesson, as ProblemDAO loads it, is one a
 * student can work through: every question can be answered and explains a
 * wrong answer, and every lesson section arrives on a step that exists.
 */
@DisplayName("Zero function lesson Integration Tests")
public class ZeroFunctionLessonTest extends BaseMysqlIT {

    private static final int ZERO_PROBLEM_ID = 0;
    private static final int ZERO_TASK_ID = 10;

    private Task task;

    @BeforeEach
    public void loadLesson() throws Exception {
        Problem problem = new ProblemDAO().retrieve(ZERO_PROBLEM_ID);
        task = problem.findTaskById(ZERO_TASK_ID);
        assertNotNull(task, "The zero function problem has no task " + ZERO_TASK_ID);
    }

    @Test
    @DisplayName("the steps teach what Z does, then mu, lambda calculus and the Turing machine")
    public void stepsLoadInTeachingOrder() {
        assertEquals(List.of(57, 58, 59, 50, 51, 60, 61, 62, 63),
                task.getSteps().stream().map(Model::getId).toList());
    }

    @Test
    @DisplayName("every multiple choice step has one correct choice and explains each wrong one")
    public void multipleChoiceStepsCanBeAnswered() {
        int multipleChoice = 0;

        for (Step step : task.getSteps()) {
            if (!step.isMultipleChoice()) {
                continue;
            }
            multipleChoice++;
            List<StepChoice> choices = step.getChoices();

            assertTrue(choices.size() >= 2, "Step " + step.getId() + " offers too few choices");
            assertEquals(1, choices.stream().filter(StepChoice::isCorrect).count(),
                    "Step " + step.getId() + " must have exactly one correct choice");
            assertEquals(choices.stream().sorted(Comparator.comparingInt(StepChoice::getSequenceIndex)).toList(),
                    choices, "Step " + step.getId() + " choices must load in SequenceIndex order");

            for (StepChoice choice : choices) {
                if (!choice.isCorrect()) {
                    assertTrue(choice.getFeedback() != null && !choice.getFeedback().isBlank(),
                            "Wrong choice " + choice.getId() + " does not say why it is wrong");
                }
            }
        }
        assertEquals(5, multipleChoice);
    }

    @Test
    @DisplayName("the correct choice is not always listed in the same place")
    public void correctChoicePositionVaries() {
        Set<Integer> positions = new HashSet<>();

        for (Step step : task.getSteps()) {
            StepChoice correct = step.correctChoice();
            if (correct != null) {
                positions.add(step.getChoices().indexOf(correct));
            }
        }
        assertTrue(positions.size() > 1, "Every correct choice is at position " + positions);
    }

    @Test
    @DisplayName("a choice's id, which the client sees, follows its place on screen rather than its correctness")
    public void choiceIdsDoNotRevealTheAnswer() {
        Set<Integer> correctLastDigits = new HashSet<>();

        for (Step step : task.getSteps()) {
            List<StepChoice> choices = step.getChoices();
            for (int i = 1; i < choices.size(); i++) {
                assertTrue(choices.get(i - 1).getId() < choices.get(i).getId(),
                        "Step " + step.getId() + " choice ids do not follow the order on screen");
            }
            StepChoice correct = step.correctChoice();
            if (correct != null) {
                correctLastDigits.add(correct.getId() % 10);
            }
        }
        assertTrue(correctLastDigits.size() > 1,
                "Every correct choice id ends in " + correctLastDigits + ", which gives the answer away");
    }

    @Test
    @DisplayName("every selection step names the representation and component it expects")
    public void selectionStepsCanBeGraded() {
        for (Step step : task.getSteps()) {
            if (step.isMultipleChoice()) {
                continue;
            }
            assertTrue(step.getChoices().isEmpty(), "Selection step " + step.getId() + " has choices");

            JsonObject data = JsonParser.parseString(step.getData()).getAsJsonObject();
            assertTrue(data.has("representation") && data.has("correctComponentId"),
                    "Selection step " + step.getId() + " cannot be graded: " + step.getData());
        }
    }

    @Test
    @DisplayName("the lesson builds up from the first step, each section arriving on a real step")
    public void lessonSectionsArriveOnSteps() {
        List<LessonSection> sections = task.getLessonSections();
        Set<Integer> stepIndexes = new HashSet<>(task.getSteps().stream().map(Step::getSequenceIndex).toList());

        assertEquals(6, sections.size());
        assertFalse(task.lessonSectionsThrough(0).isEmpty(), "The first step shows no lesson");

        for (LessonSection section : sections) {
            assertTrue(stepIndexes.contains(section.getFirstStepIndex()),
                    "Section " + section.getId() + " first appears on step index "
                    + section.getFirstStepIndex() + ", which does not exist");
        }
    }

    @Test
    @DisplayName("which choice is correct, and the feedback, are never sent to the client")
    public void choiceAnswersStayOnTheServer() {
        String json = new Gson().toJson(task);

        assertFalse(json.contains("\"correct\":"), "A choice's correctness was serialized");
        assertFalse(json.contains("\"feedback\":"), "A choice's feedback was serialized");
    }
}

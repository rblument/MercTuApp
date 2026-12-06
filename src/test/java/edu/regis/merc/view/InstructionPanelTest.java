package edu.regis.merc.view;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import edu.regis.merc.model.LessonSection;
import edu.regis.merc.model.Task;

import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;

import org.junit.jupiter.api.Test;

class InstructionPanelTest {

    @Test
    void showsTheSectionsReachedSoFarInLessonOrder() throws Exception {
        onEdt(() -> {
            InstructionPanel panel = new InstructionPanel();

            panel.showLesson(zeroTask(), 1);

            assertEquals(List.of("Natural numbers", "The zero function"), titles(panel));
            assertEquals("Z(x) = 0 gives zero, whatever its input.", panel.shownSections().get(1).getText());
        });
    }

    @Test
    void marksOnlyTheSectionsNewOnThisStep() throws Exception {
        onEdt(() -> {
            InstructionPanel panel = new InstructionPanel();
            Task task = zeroTask();

            panel.showLesson(task, 1);
            assertEquals(List.of(false, true), newFlags(panel));

            // Step 2 brings nothing new, so nothing is marked.
            panel.showLesson(task, 2);
            assertEquals(List.of(false, false), newFlags(panel));

            panel.showLesson(task, 3);
            assertEquals(List.of(false, false, true), newFlags(panel));
        });
    }

    // The highlight color alone would be lost on a student who can't tell the
    // colors apart, so a new section also carries a "New" label.
    @Test
    void aNewSectionIsLabelledNotJustColored() throws Exception {
        onEdt(() -> {
            InstructionPanel panel = new InstructionPanel();

            panel.showLesson(zeroTask(), 1);

            List<InstructionPanel.SectionView> shown = panel.shownSections();
            assertFalse(labelTexts(shown.get(0)).contains(InstructionPanel.NEW_LABEL));
            assertTrue(labelTexts(shown.get(1)).contains(InstructionPanel.NEW_LABEL));
        });
    }

    @Test
    void withoutALessonItSaysSo() throws Exception {
        onEdt(() -> {
            InstructionPanel panel = new InstructionPanel();

            assertTrue(panel.shownSections().isEmpty());
            assertTrue(texts(panel).contains(InstructionPanel.NO_LESSON));

            panel.showLesson(new Task(), 0);

            assertTrue(panel.shownSections().isEmpty());
            assertTrue(texts(panel).contains(InstructionPanel.NO_LESSON));
        });
    }

    @Test
    void showingAnotherLessonReplacesTheLastOne() throws Exception {
        onEdt(() -> {
            InstructionPanel panel = new InstructionPanel();
            Task other = new Task();
            other.addLessonSection(section(0, 0, "Successor", "S(x) gives the next Natural number."));

            panel.showLesson(zeroTask(), 3);
            panel.showLesson(other, 0);

            assertEquals(List.of("Successor"), titles(panel));
            assertFalse(texts(panel).contains(InstructionPanel.NO_LESSON));
        });
    }

    private static Task zeroTask() {
        Task task = new Task();
        task.addLessonSection(section(0, 0, "Natural numbers", "The Natural numbers start at zero."));
        task.addLessonSection(section(1, 1, "The zero function", "Z(x) = 0 gives zero, whatever its input."));
        task.addLessonSection(section(2, 3, "Zero in lambda calculus", "λs.λz.z gives back z."));
        return task;
    }

    private static LessonSection section(int sequenceIndex, int firstStepIndex, String title, String text) {
        LessonSection section = new LessonSection();
        section.setSequenceIndex(sequenceIndex);
        section.setFirstStepIndex(firstStepIndex);
        section.setTitle(title);
        section.setText(text);
        return section;
    }

    private static List<String> titles(InstructionPanel panel) {
        return panel.shownSections().stream().map(InstructionPanel.SectionView::getTitle).toList();
    }

    private static List<Boolean> newFlags(InstructionPanel panel) {
        return panel.shownSections().stream().map(InstructionPanel.SectionView::isNew).toList();
    }

    private static List<String> labelTexts(Container root) {
        List<String> found = new ArrayList<>();
        for (Component child : components(root)) {
            if (child instanceof JLabel label) {
                found.add(label.getText());
            }
        }
        return found;
    }

    private static List<String> texts(Container root) {
        List<String> found = new ArrayList<>();
        for (Component child : components(root)) {
            if (child instanceof JTextComponent text) {
                found.add(text.getText());
            }
        }
        return found;
    }

    private static List<Component> components(Container root) {
        List<Component> found = new ArrayList<>();
        for (Component child : root.getComponents()) {
            found.add(child);
            if (child instanceof Container container) {
                found.addAll(components(container));
            }
        }
        return found;
    }

    private static void onEdt(Runnable test) throws InterruptedException {
        try {
            SwingUtilities.invokeAndWait(test);
        } catch (InvocationTargetException ex) {
            if (ex.getCause() instanceof Error error) {
                throw error;
            }
            throw new AssertionError(ex.getCause());
        }
    }
}

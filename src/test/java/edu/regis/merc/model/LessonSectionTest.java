package edu.regis.merc.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.google.gson.Gson;

public class LessonSectionTest {

    @Test
    void sectionAppearsOnItsFirstStepAndStaysAfter() {
        LessonSection section = section(0, 2, "Zero");

        assertFalse(section.isVisibleAt(1));
        assertTrue(section.isVisibleAt(2));
        assertTrue(section.isVisibleAt(5));
    }

    @Test
    void onlyItsFirstStepCountsAsNew() {
        LessonSection section = section(0, 2, "Zero");

        assertFalse(section.isIntroducedAt(1));
        assertTrue(section.isIntroducedAt(2));
        assertFalse(section.isIntroducedAt(3));
    }

    // Sections are added out of order to show the lesson order comes from
    // SequenceIndex, not from the order the rows were loaded.
    @Test
    void taskShowsTheSectionsReachedSoFarInLessonOrder() {
        Task task = new Task();
        task.addLessonSection(section(1, 2, "The zero function"));
        task.addLessonSection(section(2, 4, "Zero in lambda calculus"));
        task.addLessonSection(section(0, 0, "Natural numbers"));

        assertEquals(List.of("Natural numbers"), titles(task.lessonSectionsThrough(0)));
        assertEquals(List.of("Natural numbers", "The zero function"), titles(task.lessonSectionsThrough(2)));
        assertEquals(List.of("Natural numbers", "The zero function"), titles(task.lessonSectionsThrough(3)));
        assertEquals(List.of("Natural numbers", "The zero function", "Zero in lambda calculus"),
                titles(task.lessonSectionsThrough(4)));
    }

    @Test
    void taskWithoutALessonShowsNothing() {
        Task task = new Task();

        assertTrue(task.lessonSectionsThrough(3).isEmpty());

        task.setLessonSections(null);

        assertTrue(task.lessonSectionsThrough(3).isEmpty());
    }

    // The client receives its task inside the session JSON, so the lesson has
    // to survive the trip.
    @Test
    void lessonTravelsWithItsTaskAsJson() {
        Task task = new Task(7);
        LessonSection sent = section(0, 1, "Natural numbers");
        sent.setText("The Natural numbers start at zero.");
        task.addLessonSection(sent);

        Gson gson = new Gson();
        Task received = gson.fromJson(gson.toJson(task), Task.class);

        LessonSection section = received.getLessonSections().get(0);
        assertEquals("Natural numbers", section.getTitle());
        assertEquals("The Natural numbers start at zero.", section.getText());
        assertEquals(1, section.getFirstStepIndex());
    }

    private static LessonSection section(int sequenceIndex, int firstStepIndex, String title) {
        LessonSection section = new LessonSection();
        section.setSequenceIndex(sequenceIndex);
        section.setFirstStepIndex(firstStepIndex);
        section.setTitle(title);
        return section;
    }

    private static List<String> titles(List<LessonSection> sections) {
        return sections.stream().map(LessonSection::getTitle).toList();
    }
}

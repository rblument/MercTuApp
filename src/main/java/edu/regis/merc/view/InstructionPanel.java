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

import edu.regis.merc.model.LessonSection;
import edu.regis.merc.model.Task;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.Scrollable;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;

/**
 * The background/instruction panel: the lesson that teaches the concepts
 * behind the current task, so the questions that follow make sense.
 *
 * <p>It shows every lesson section the student has reached, in lesson order,
 * so the lesson builds up as they work through the task's steps while earlier
 * material stays on screen to refer back to. Sections that first appear on the
 * current step are marked as new, with a "New" label as well as a highlighted
 * background so the mark does not rely on color alone, and the panel scrolls
 * to the first of them.
 *
 * @author AndrewBazen
 */
public class InstructionPanel extends JPanel {

    /**
     * Shown in place of the lesson when the task has none.
     */
    static final String NO_LESSON = "There is no background for this task yet.";

    /**
     * The label that marks a section as new on the current step.
     */
    static final String NEW_LABEL = "New";

    private static final Color NEW_BACKGROUND = new Color(255, 248, 214);
    private static final Color NEW_ACCENT = new Color(184, 134, 11);
    private static final Color NEW_LABEL_COLOR = new Color(110, 70, 0);
    private static final Font TITLE_FONT = new Font(Font.SANS_SERIF, Font.BOLD, 15);
    private static final Font TEXT_FONT = new Font(Font.SANS_SERIF, Font.PLAIN, 14);

    /**
     * Holds one SectionView per visible section, or the NO_LESSON message.
     */
    private final LessonContent content;

    public InstructionPanel() {
        setBorder(BorderFactory.createTitledBorder("Background"));
        setLayout(new BorderLayout());

        content = new LessonContent();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));

        JScrollPane scrollPane = new JScrollPane(content);
        scrollPane.setBorder(null);
        scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        add(scrollPane, BorderLayout.CENTER);

        showLesson(null, 0);
    }

    /**
     * Show the given task's lesson as it stands on the given step: every
     * section that has appeared by that step, with the ones that first appear
     * on it marked as new.
     *
     * @param task the task whose lesson to show, or null if there is none
     * @param stepIndex the sequence index of the student's current step
     */
    public void showLesson(Task task, int stepIndex) {
        content.removeAll();

        List<LessonSection> sections = task == null ? List.of() : task.lessonSectionsThrough(stepIndex);

        if (sections.isEmpty()) {
            content.add(createText(NO_LESSON));
        }

        SectionView firstNew = null;

        for (LessonSection section : sections) {
            SectionView view = new SectionView(section, section.isIntroducedAt(stepIndex));
            content.add(view);

            if (firstNew == null && view.isNew()) {
                firstNew = view;
            }
        }

        content.revalidate();
        content.repaint();

        // revalidate() queues the layout on the event thread, so this runs
        // after it: scroll to the first new section if the step brought one,
        // otherwise back to the top of the lesson.
        SectionView scrollTo = firstNew;
        SwingUtilities.invokeLater(() -> {
            if (scrollTo != null) {
                scrollTo.scrollRectToVisible(new Rectangle(0, 0, scrollTo.getWidth(), scrollTo.getHeight()));
            } else {
                content.scrollRectToVisible(new Rectangle(0, 0, 1, 1));
            }
        });
    }

    /**
     * The section views currently shown, in lesson order.
     *
     * @return the visible sections, possibly empty
     */
    List<SectionView> shownSections() {
        List<SectionView> shown = new ArrayList<>();

        for (Component child : content.getComponents()) {
            if (child instanceof SectionView view) {
                shown.add(view);
            }
        }
        return shown;
    }

    private static JTextArea createText(String text) {
        JTextArea area = new JTextArea(text);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setOpaque(false);
        area.setFont(TEXT_FONT);
        area.setAlignmentX(LEFT_ALIGNMENT);
        return area;
    }

    /**
     * One lesson section: its title, its text and, when it is new on the
     * current step, the "New" label and highlight.
     */
    static final class SectionView extends JPanel {

        private final String title;
        private final String text;
        private final boolean isNew;

        SectionView(LessonSection section, boolean isNew) {
            this.title = section.getTitle();
            this.text = section.getText();
            this.isNew = isNew;

            setLayout(new BorderLayout(0, 4));
            setAlignmentX(LEFT_ALIGNMENT);

            JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            header.setOpaque(false);

            JLabel titleLabel = new JLabel(title);
            titleLabel.setFont(TITLE_FONT);
            header.add(titleLabel);

            if (isNew) {
                JLabel newLabel = new JLabel(NEW_LABEL);
                newLabel.setFont(TITLE_FONT);
                newLabel.setForeground(NEW_LABEL_COLOR);
                newLabel.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 0));
                header.add(newLabel);
            }

            add(header, BorderLayout.NORTH);
            add(createText(text), BorderLayout.CENTER);

            if (isNew) {
                setOpaque(true);
                setBackground(NEW_BACKGROUND);
                setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createCompoundBorder(
                                BorderFactory.createEmptyBorder(0, 0, 8, 0),
                                BorderFactory.createMatteBorder(0, 4, 0, 0, NEW_ACCENT)),
                        BorderFactory.createEmptyBorder(6, 8, 6, 8)));
            } else {
                setOpaque(false);
                setBorder(BorderFactory.createEmptyBorder(6, 12, 14, 8));
            }
        }

        String getTitle() {
            return title;
        }

        String getText() {
            return text;
        }

        boolean isNew() {
            return isNew;
        }
    }

    /**
     * Holds the sections and follows the viewport's width, so long lesson
     * text wraps instead of widening the panel.
     */
    private static final class LessonContent extends JPanel implements Scrollable {

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return orientation == SwingConstants.VERTICAL ? visible.height : visible.width;
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }
}

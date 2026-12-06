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

import edu.regis.merc.model.StepChoice;

import java.awt.Component;
import java.awt.Font;
import java.util.ArrayList;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JPanel;
import javax.swing.JRadioButton;

/**
 * The answers offered on a multiple choice step, one radio button each,
 * shown under the tutor's prompt.
 *
 * <p>It is hidden on any other kind of step, where the student answers by
 * selecting a component of one of the computational models instead.
 *
 * @author AndrewBazen
 */
public class MultipleChoiceView extends JPanel {

    private static final Font CHOICE_FONT = new Font(Font.SANS_SERIF, Font.PLAIN, 14);

    /**
     * Makes the buttons mutually exclusive.
     */
    private ButtonGroup group = new ButtonGroup();

    /**
     * The buttons shown, in the order the choices are listed.
     */
    private final List<ChoiceButton> buttons = new ArrayList<>();

    public MultipleChoiceView() {
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setBorder(BorderFactory.createEmptyBorder(0, 10, 6, 10));
        setOpaque(false);
        showChoices(List.of());
    }

    /**
     * Show the given choices, with none selected, or hide this view if there
     * are none.
     *
     * @param choices the step's choices in the order to list them
     */
    public void showChoices(List<StepChoice> choices) {
        removeAll();
        buttons.clear();
        group = new ButtonGroup();

        List<StepChoice> listed = choices == null ? List.of() : choices;

        for (StepChoice choice : listed) {
            ChoiceButton button = new ChoiceButton(choice);
            group.add(button);
            buttons.add(button);
            add(button);
        }

        setVisible(!listed.isEmpty());
        revalidate();
        repaint();
    }

    /**
     * Return the id of the choice the student has selected.
     *
     * @return the selected choice's id, or null if none is selected
     */
    public Integer getSelectedChoiceId() {
        for (ChoiceButton button : buttons) {
            if (button.isSelected()) {
                return button.choiceId;
            }
        }
        return null;
    }

    /**
     * Select the choice with the given id, as the student would by clicking
     * it. Does nothing if no shown choice has that id.
     *
     * @param choiceId the id of the choice to select
     */
    void select(int choiceId) {
        for (ChoiceButton button : buttons) {
            if (button.choiceId == choiceId) {
                button.setSelected(true);
            }
        }
    }

    /**
     * Return the text of the shown choice with the given id.
     *
     * @param choiceId the id of a choice
     * @return its text, or null if no shown choice has that id
     */
    public String choiceText(int choiceId) {
        for (ChoiceButton button : buttons) {
            if (button.choiceId == choiceId) {
                return button.getText();
            }
        }
        return null;
    }

    /**
     * The texts of the choices shown, in order.
     *
     * @return the choice texts, empty if this view is hidden
     */
    List<String> shownChoices() {
        return buttons.stream().map(ChoiceButton::getText).toList();
    }

    /**
     * A radio button that remembers which choice it stands for.
     */
    private static final class ChoiceButton extends JRadioButton {

        private final int choiceId;

        ChoiceButton(StepChoice choice) {
            super(choice.getText());
            this.choiceId = choice.getId();
            setFont(CHOICE_FONT);
            setOpaque(false);
            setAlignmentX(Component.LEFT_ALIGNMENT);
        }
    }
}

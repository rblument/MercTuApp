package edu.regis.merc.view;

import java.awt.Component;
import java.awt.Container;
import java.awt.Rectangle;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JRootPane;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NewAccountPanelTest {

    @Test void backNavigatesEvenWhenAccountCreationIsDisabled() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicInteger navigations = new AtomicInteger();
            NewAccountPanel panel = new NewAccountPanel(navigations::incrementAndGet);

            assertFalse(button(panel, "Create Account").isEnabled());
            JButton back = button(panel, "Back");
            assertTrue(back.isEnabled());
            back.doClick(0);
            assertEquals(1, navigations.get());
        });
    }

    @Test void activatingAccountCardSetsItsButtonAsTheRootPaneDefault() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JRootPane root = new JRootPane();
            NewAccountPanel panel = new NewAccountPanel(() -> { });
            root.setContentPane(panel);
            root.setDefaultButton(new JButton("Sign In"));

            panel.updateFocus();

            assertSame(button(panel, "Create Account"), root.getDefaultButton());
        });
    }

    @Test void validationRowKeepsBothButtonsInPlaceWhenTheMessageClears() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            NewAccountPanel panel = new NewAccountPanel(() -> { });
            JButton back = button(panel, "Back");
            JButton create = button(panel, "Create Account");
            Container form = back.getParent();
            JLabel validation = null;
            for (Component component : form.getComponents()) {
                if (component instanceof JLabel label && label.getText().contains("highlighted in red")) {
                    validation = label;
                    break;
                }
            }
            assertNotNull(validation);
            // Give the form enough space for the platform's Swing font metrics.
            form.setSize(form.getPreferredSize());
            form.doLayout();
            Rectangle backBounds = back.getBounds();
            Rectangle createBounds = create.getBounds();
            assertTrue(validation.getHeight() > 0);
            assertEquals(validation.getPreferredSize(), validation.getSize());
            assertTrue(validation.getY() + validation.getHeight() <= backBounds.y);
            assertTrue(validation.getY() + validation.getHeight() <= createBounds.y);

            validation.setText("");
            form.doLayout();

            assertEquals(backBounds, back.getBounds());
            assertEquals(createBounds, create.getBounds());
        });
    }

    private JButton button(Container parent, String text) {
        for (Component component : parent.getComponents()) {
            if (component instanceof JButton button && text.equals(button.getText())) return button;
            if (component instanceof Container child) {
                JButton button = button(child, text);
                if (button != null) return button;
            }
        }
        return null;
    }
}

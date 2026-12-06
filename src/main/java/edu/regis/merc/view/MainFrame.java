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
import edu.regis.merc.model.TutoringSession;
import java.awt.Dimension;
import java.awt.Toolkit;
import javax.swing.JFrame;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.Timer;

/**
 * The primary GUI window in the ShaTu application.
 *
 * Most of the display functionality is handled by child component views.
 *
 * @author rickb
 */
public class MainFrame extends JFrame {

    /**
     * The singleton instance of this frame.
     */
    private final static MainFrame SINGLETON = new MainFrame();

    /**
     * Return the singleton instance of this frame.
     *
     * @return the MainFrame singleton
     */
    public static MainFrame instance() {
        return SINGLETON;
    }

    /**
     * The size of this frame will the size of the user's screen minus this
     * screen size inset.
     */
    private static final int SCREEN_SIZE_INSET = 50;

    /**
     * The SHA tutoring session displayed in this frame.
     */
    private TutoringSession model;

    /**
     * The primary view displayed in this frame.
     */
    private TutoringSessionView view;

    private Timer inactivityTimer; // Timer for inactivity tracking

    /**
     * Initialize and layout the child components displayed in this frame.
     */
    private MainFrame() {
        super("MERC");

        // Get screen dimensions
        Dimension screenSize = Toolkit.getDefaultToolkit().getScreenSize();

        // 70% of the screen's width: the lesson column sits to the left of the
        // three models, which need about half the screen on their own.
        int width = (int) (screenSize.width * 0.7);
        int height = (int) (screenSize.height);
        setSize(width, height);

        setJMenuBar(createMenuBar());

        initializeComponents();
        layoutComponents();

        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);

        addWindowListener(TutoringSessionView.closeListener(this::requestClose));

        setVisible(false);
    }

    /**
     * Update the current model with changes made in this frame and return it.
     *
     * @return the Session model
     */
    public TutoringSession getModel() {
        // ToDo: Ask to update?
        updateModel();

        return model;
    }

    /**
     * Display the given model in this frame.
     *
     * @param model a Session model
     */
    public void setModel(TutoringSession model) {
        // ToDo: Ask to save changes to existing model?
        this.model = model;
        view.setModel(model);
    }

    /** Shared Close/X entry point; the main frame owns the active authenticated session. */
    public void requestClose() {
        if (!javax.swing.SwingUtilities.isEventDispatchThread()) {
            javax.swing.SwingUtilities.invokeLater(this::requestClose);
            return;
        }
        if (model == null) {
            MercApp.shutdown();
        } else {
            view.closeSession();
        }
    }

    /** Ask whether to exit after a connection failure prevented logout confirmation. */
    boolean confirmOfflineExit() {
        return JOptionPane.showConfirmDialog(this,
                "The server could not be reached to sign out. Do you want to exit anyway?",
                "Exit application", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE)
                == JOptionPane.YES_OPTION;
    }

    /** Drop the active session and its views. */
    public void clearSession() {
        view.setModel(null);
        setVisible(false);
        initializeComponents();
        layoutComponents();
    }

    /**
     * Create the child components used in this frame.
     */
    private void initializeComponents() {
        view = new TutoringSessionView();
        view.setSessionListener(session -> model = session);

    }

    /**
     * Layout the child components used in this frame.
     */
    private void layoutComponents() {
        setContentPane(view);
    }

    /**
     * Update the current model with any changes made in this frame's view.
     */
    private void updateModel() {

    }

    /**
     * Display the current model in this frame's view.
     */
    private void updateView() {
    }

    /**
     * Create the File menu appearing in the menubar
     */
    private JMenuBar createMenuBar() {
        // ToDo: Do we need a menu bar?
        JMenuBar menuBar = new JMenuBar();

        JMenu menu = new JMenu("File");

        JMenuItem item = new JMenuItem("File");

        menu.add(item);

        menu.addSeparator();

        menuBar.add(menu);

        return menuBar;
    }
}

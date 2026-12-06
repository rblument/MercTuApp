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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import edu.regis.merc.model.LessonSection;
import edu.regis.merc.model.Problem;
import edu.regis.merc.model.Task;

/**
 * Integration tests for how ProblemDAO loads a task's lesson sections. Each
 * test inserts its own Problem, Task and LessonSection rows, so the seed data
 * is left as it is.
 */
@DisplayName("ProblemDAO lesson section Integration Tests")
public class LessonSectionDAOTest extends BaseMysqlIT {

    // Outside the seeded ids and units, and apart from ProblemDAOTest's 9001,
    // so a leftover row can't show up in a student's unit or another test.
    private static final int TEST_PROBLEM_ID = 9002;
    private static final int TEST_UNIT_ID = 9002;
    private static final int TEST_TASK_ID = 9002;
    private static final int OTHER_TASK_ID = 9003;

    @BeforeEach
    public void setUp() throws SQLException {
        try (Connection conn = DriverManager.getConnection(MySqlDAO.getURL())) {
            try (PreparedStatement stmt = conn.prepareStatement(
                    "INSERT INTO Problem (Id, Title, Description, UnitId, SequenceIndex,"
                    + " TuringMachineId, LambdaCalculusId, MuRecursiveFunctionId)"
                    + " VALUES (?, ?, ?, ?, 0, NULL, NULL, NULL)")) {
                stmt.setInt(1, TEST_PROBLEM_ID);
                stmt.setString(2, "Test lesson problem");
                stmt.setString(3, "Loads lesson sections for LessonSectionDAOTest.");
                stmt.setInt(4, TEST_UNIT_ID);
                stmt.executeUpdate();
            }
            try (PreparedStatement stmt = conn.prepareStatement(
                    "INSERT INTO Task (Id, ProblemId, SequenceIndex, Title, Description)"
                    + " VALUES (?, ?, 0, ?, ?)")) {
                stmt.setInt(1, TEST_TASK_ID);
                stmt.setInt(2, TEST_PROBLEM_ID);
                stmt.setString(3, "Test lesson task");
                stmt.setString(4, "Holds the lesson under test.");
                stmt.executeUpdate();
            }
        }
    }

    @AfterEach
    public void tearDown() throws SQLException {
        try (Connection conn = DriverManager.getConnection(MySqlDAO.getURL())) {
            try (PreparedStatement stmt = conn.prepareStatement(
                    "DELETE FROM LessonSection WHERE TaskId IN (?, ?)")) {
                stmt.setInt(1, TEST_TASK_ID);
                stmt.setInt(2, OTHER_TASK_ID);
                stmt.executeUpdate();
            }
            try (PreparedStatement stmt = conn.prepareStatement("DELETE FROM Task WHERE Id = ?")) {
                stmt.setInt(1, TEST_TASK_ID);
                stmt.executeUpdate();
            }
            try (PreparedStatement stmt = conn.prepareStatement("DELETE FROM Problem WHERE Id = ?")) {
                stmt.setInt(1, TEST_PROBLEM_ID);
                stmt.executeUpdate();
            }
        }
    }

    // The rows go in out of order, and a section of another task goes in too,
    // so the test shows the order comes from SequenceIndex and only this
    // task's sections are loaded.
    @Test
    @DisplayName("A task's lesson sections load in lesson order")
    public void testSectionsLoadInLessonOrder() throws Exception {
        insertSection(90023, TEST_TASK_ID, 2, "Zero in lambda calculus", "λs.λz.z gives back z.", 4);
        insertSection(90021, TEST_TASK_ID, 0, "Natural numbers", "The Natural numbers start at zero.", 0);
        insertSection(90024, OTHER_TASK_ID, 0, "Another task", "Belongs to a different task.", 0);
        insertSection(90022, TEST_TASK_ID, 1, "The zero function", "Z(x) = 0 gives zero.", 1);

        List<LessonSection> sections = loadTestTask().getLessonSections();

        assertEquals(List.of("Natural numbers", "The zero function", "Zero in lambda calculus"),
                sections.stream().map(LessonSection::getTitle).toList());

        LessonSection lambda = sections.get(2);
        assertEquals(90023, lambda.getId());
        assertEquals("λs.λz.z gives back z.", lambda.getText());
        assertEquals(2, lambda.getSequenceIndex());
        assertEquals(4, lambda.getFirstStepIndex());
    }

    @Test
    @DisplayName("A task without a lesson loads an empty one")
    public void testTaskWithoutALessonLoadsEmpty() throws Exception {
        Task task = loadTestTask();

        assertNotNull(task.getLessonSections());
        assertTrue(task.getLessonSections().isEmpty());
    }

    private Task loadTestTask() throws Exception {
        Problem problem = new ProblemDAO().retrieve(TEST_PROBLEM_ID);
        Task task = problem.findTaskById(TEST_TASK_ID);

        assertNotNull(task, "The test task was not loaded with its problem");
        return task;
    }

    private void insertSection(int id, int taskId, int sequenceIndex, String title, String text,
            int firstStepIndex) throws SQLException {
        try (Connection conn = DriverManager.getConnection(MySqlDAO.getURL());
                PreparedStatement stmt = conn.prepareStatement(
                        "INSERT INTO LessonSection (Id, TaskId, SequenceIndex, Title, Text, FirstStepIndex)"
                        + " VALUES (?, ?, ?, ?, ?, ?)")) {
            stmt.setInt(1, id);
            stmt.setInt(2, taskId);
            stmt.setInt(3, sequenceIndex);
            stmt.setString(4, title);
            stmt.setString(5, text);
            stmt.setInt(6, firstStepIndex);
            stmt.executeUpdate();
        }
    }
}

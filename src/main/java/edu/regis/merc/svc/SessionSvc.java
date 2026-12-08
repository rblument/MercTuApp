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
package edu.regis.merc.svc;

import edu.regis.merc.err.IllegalArgException;
import edu.regis.merc.err.NonRecoverableException;
import edu.regis.merc.err.ObjNotFoundException;
import edu.regis.merc.model.PendingStep;
import edu.regis.merc.model.TutoringSession;
import edu.regis.merc.model.PendingStep;

/**
 * Specifies the API for Session life-cycle maintenance (CRUD persistence).
 *
 * @author rickb
 */
public interface SessionSvc {
    /**
     * Insert the given session into the database.
     *
     * @param session the TutoringSession to create.
     * @throws IllegalArgException a session for the associated student account
     * already exists.
     * @throws NonRecoverableException perhaps see getCause().getErrorCode().
     */
    void create(TutoringSession session) throws IllegalArgException, NonRecoverableException;

    /**
     * Return the session with the specified id (this is a full session with all
     * events versus a digest).
     *
     * @param student the student whose session to return
     * @return the Session for the given user id
     * @throws ObjNotFoundException no trial with the given id exists
     * @throws NonRecoverableException perhaps see getCause().getErrorCode().
     */
    TutoringSession retrieve(String student) throws ObjNotFoundException, NonRecoverableException;

    /**
     * Return the security token (from the DB) for the given user id
     *
     * @param userId
     * @return The SHA-256 encrypted security token string.
     * @throws ObjNotFoundException No session with the given user id exists.
     * @throws NonRecoverableException perhaps see getCause().getErrorCode().
     */
    String retrieveSecurityToken(String userId) throws ObjNotFoundException, NonRecoverableException;

    /** Replace only the authentication token; leave all tutoring progress unchanged. */
    void replaceSecurityToken(String userId, String token) throws ObjNotFoundException, NonRecoverableException;

    /** Revoke only if this is still the current token (a delayed logout must not revoke a new login). */
    boolean revokeSecurityToken(String userId, String token) throws NonRecoverableException;

    /**
     * Update the session in formation in the database using the given session.
     *
     * @param session a Session containing new information.
     * @throws ObjNotFoundException the session does not exist in the database.
     * @throws NonRecoverableException perhaps see getCause().getErrorCode().
     */
    void update(TutoringSession session) throws ObjNotFoundException, NonRecoverableException;

    /**
     * Persist the current step of the given session's current task.
     *
     * Call this after changing the session's pending-step state in memory --
     * completing a step or advancing to the next one. Without it those changes
     * live only in the session object and are lost when the session is next
     * read back from the database.
     *
     * This also writes the step's hint index, though nothing currently changes
     * it server side: the client advances its own copy without telling the
     * tutor, so hint position is still lost between requests.
     *
     * If the current step has not been saved before, which is the case
     * immediately after {@link edu.regis.merc.model.PendingTask#advanceStep()},
     * the step it replaced is marked completed, the new step is inserted, and
     * the task is repointed at it. All of that applies as one transaction.
     *
     * @param session a TutoringSession whose current step has changed.
     * @throws NonRecoverableException perhaps see getCause().getErrorCode().
     */
    void updateCurrentStep(TutoringSession session) throws NonRecoverableException;

    enum StepCounter { INCORRECT_ATTEMPTS, HINTS }
    enum SubmissionSave { SAVED, EXHAUSTED, STALE }

    /** Usage after the request, or -1 if the token or occurrence is no longer current. */
    record StepUsage(int used, boolean consumed) { }

    StepUsage consumeStepAllowance(int sessionId, PendingStep step, String token,
            StepCounter counter, int limit) throws NonRecoverableException;

    /**
     * Persist the task and step the given session is now on.
     *
     * Where updateCurrentStep moves a student within a task, this moves them
     * to a different task -- either the next one in the same problem, or the
     * first one of a new problem. Call it after the session has been pointed at
     * the new task in memory; the caller chooses which, this only writes it.
     *
     * @param session a TutoringSession already pointed at its new task.
     * @throws NonRecoverableException perhaps see getCause().getErrorCode().
     */
    void updateCurrentTask(TutoringSession session) throws NonRecoverableException;

    /**
     * Save a completed occurrence and its destination together, provided the presented
     * token and unfinished occurrence are still current at the time of the write.
     *
     * @param attemptLimit the submission cap, or null for an answer reveal
     * @return the result of the guarded transition
     */
    SubmissionSave saveProgress(TutoringSession session, PendingStep finished, String presentedToken,
            boolean changedTask, Integer attemptLimit) throws NonRecoverableException;

    /**
     * Delete the session from the database for the given student user id.
     *
     * @param userId the student's user id (email: user@university.edu)
     * @throws NonRecoverableException
     */
    void delete(String userId) throws NonRecoverableException;
}

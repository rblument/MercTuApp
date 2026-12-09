package edu.regis.merc.view.act;

import edu.regis.merc.svc.TutorReply;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CreateAccountActionTest {

    @Test void missingReplyOrStatusShowsTheMercTuError() {
        String expected = "An unexpected error occurred. Please contact MercTu support.";
        assertEquals(expected, CreateAccountAction.failureMessage(null, "student@example.test"));
        assertEquals(expected, CreateAccountAction.failureMessage(new TutorReply((String) null), "student@example.test"));
    }

    @Test void genericFailureDoesNotDisplayServerDetails() {
        TutorReply error = new TutorReply(":ERR", "internal error details");
        assertEquals("An unexpected error occurred. Please contact MercTu support.",
                CreateAccountAction.failureMessage(error, "student@example.test"));
    }
}

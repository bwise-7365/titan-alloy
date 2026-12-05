package fixtures.slop;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Fixture for rule 25: tests that assert nothing, and assertions on literals. */
public class NotesTest {

    @Test
    public void runs() {
        int n = compute(2);
        compute(n);
    }

    @Test
    public void holds() {
        assertTrue(true);
        assertEquals(4, compute(2));
        assertEquals("four", 4, 4);
    }

    @Test
    public void helped() {
        even(compute(2));
    }

    @Test
    public void mustFail() {
        try {
            compute(-1);
            assertTrue("nothing was thrown", false);
        } catch (IllegalArgumentException expected) {
            assertEquals("negative", expected.getMessage());
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void expects() {
        compute(-1);
    }

    private static void even(int a) {
        assertEquals(0, a % 2);
    }

    private static int compute(int a) {
        if (a < 0) {
            throw new IllegalArgumentException("negative");
        }
        return a * 2;
    }
}

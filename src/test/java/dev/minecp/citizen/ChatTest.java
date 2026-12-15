package dev.minecp.citizen;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class ChatTest {
    @Test
    void mostUrgentFirstAndGoneWithItsCause() {
        Chat chat = new Chat();
        AtomicBoolean stuck = new AtomicBoolean(true);
        chat.raise("pending", Chat.Priority.PENDING, () -> true);
        chat.raise("stuck", Chat.Priority.BLOCKING, stuck::get);
        assertEquals("stuck", chat.visible(0).getFirst().text);
        assertEquals(Chat.Priority.BLOCKING, chat.top(0));
        stuck.set(false);
        chat.check(0);
        assertEquals(Chat.Priority.PENDING, chat.top(0));
    }

    @Test
    void answersHideByTheModsTimes() {
        Chat chat = new Chat();
        chat.raise("a", Chat.Priority.PENDING, () -> true);
        chat.answer("a", Chat.Answer.REMIND, 0);
        assertNull(chat.top(20L * 60 * 60 - 1));
        assertNotNull(chat.top(20L * 60 * 60));
    }

    @Test
    void notificationEndsWhenAcknowledgedAndStaysQuietForItsTime() {
        long hour = 20L * 60 * 60, five = 20L * 60 * 5;
        Chat chat = new Chat();
        chat.notice("far", Chat.Priority.IMPORTANT);
        chat.answer("far", Chat.Answer.REMIND, 0); // only hides it
        chat.check(0);
        assertEquals(1, chat.visible(hour).size());
        chat.answer("far", Chat.Answer.OKAY, hour);
        chat.check(hour);
        assertTrue(chat.visible(Long.MAX_VALUE).isEmpty());
        chat.notice("far", Chat.Priority.IMPORTANT); // its cause again within the 5 minutes: still quiet
        chat.check(hour + five - 1);
        assertTrue(chat.visible(hour + five - 1).isEmpty());
        chat.check(hour + five);
        chat.notice("far", Chat.Priority.IMPORTANT); // after them: a new line
        assertEquals(1, chat.visible(hour + five).size());
    }

    @Test
    void oneRequestAtATime() {
        Chat chat = new Chat();
        chat.request("planks", () -> true);
        chat.request("stone", () -> true);
        chat.raise("stuck", Chat.Priority.BLOCKING, () -> true);
        chat.answer("planks", Chat.Answer.OKAY, 0);
        assertEquals(java.util.List.of("stuck"), chat.visible(1).stream().map(l -> l.text).toList(), "the other request waits");
        long gap = Chat.REQUEST_GAP;
        assertEquals("stone", chat.visible(gap).get(1).text, "then the one not answered yet comes first");
        Chat after = new Chat();
        after.load(chat.save(1));
        after.request("stone", () -> true);
        assertTrue(after.visible(1).isEmpty(), "the gap survives a restart");
    }

    @Test
    void answerForAStaleCopyIsIgnored() {
        Chat chat = new Chat();
        AtomicBoolean on = new AtomicBoolean(true);
        chat.raise("x", Chat.Priority.BLOCKING, on::get);
        on.set(false);
        chat.check(0);
        chat.answer("x", Chat.Answer.IGNORE, 0); // gone: nothing to hide
        on.set(true);
        chat.raise("x", Chat.Priority.BLOCKING, on::get);
        assertEquals(Chat.Priority.BLOCKING, chat.top(1));
    }

    @Test
    void answersAndNoticesSurviveARestart() {
        Chat chat = new Chat();
        chat.raise("stuck", Chat.Priority.BLOCKING, () -> true);
        chat.answer("stuck", Chat.Answer.IGNORE, 100);
        chat.notice("far; away", Chat.Priority.IMPORTANT);
        var saved = chat.save(200);

        Chat after = new Chat();
        after.load(saved);
        assertEquals("far; away", after.visible(200).getFirst().text, "the notification is back, text intact");
        after.raise("stuck", Chat.Priority.BLOCKING, () -> true); // its cause raises it again
        assertEquals(1, after.visible(200).size(), "still hidden");
        assertEquals(2, after.visible(100 + 20L * 60 * 60 * 6).size(), "until its 6 hours are up");
        assertTrue(after.save(Long.MAX_VALUE).stream().noneMatch(x -> x.startsWith("hidden")), "spent answers aren't saved");
    }
}

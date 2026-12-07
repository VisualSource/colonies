package dev.minecp.citizen;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * What a citizen has to say to players (the mod's interactions, CitizenData.citizenChatOptions): each line is kept
 * while its condition holds, keyed by its text as the mod's are by their inquiry. A player's answer hides it for a
 * while, by the mod's times (ServerCitizenInteraction): "I will work on it" and "Skip" 5 minutes, "Remind me later"
 * an hour, "Don't mention it again" 6 hours. A notification (the mod's SimpleNotificationInteraction) holds until
 * answered with the first or third of those. Answers and unanswered notifications are saved (see {@link #save}).
 */
public final class Chat {
    /** The mod's ChatPriority, lowest first; HIDDEN is left out, as nothing of ours uses it. */
    public enum Priority { CHITCHAT, PENDING, IMPORTANT, BLOCKING }

    /** The mod's answers and how long each hides a line, in ticks. */
    public enum Answer {
        OKAY("I will work on it!", 20L * 60 * 5),
        IGNORE("Please don't mention it again!", 20L * 60 * 60 * 6),
        REMIND("Please remind me later!", 20L * 60 * 60),
        SKIP("Skip the chit-chat", 20L * 60 * 5);

        public final String label;
        final long hides;

        Answer(String label, long hides) {
            this.label = label;
            this.hides = hides;
        }
    }

    public static final class Line {
        public final String text;
        public final Priority priority;
        private final BooleanSupplier valid; // null: a notification, kept until answered
        private long hiddenUntil;
        private boolean answered;

        private Line(String text, Priority priority, BooleanSupplier valid) {
            this.text = text;
            this.priority = priority;
            this.valid = valid;
        }

        private boolean valid() {
            return valid == null ? !answered : valid.getAsBoolean();
        }
    }

    private final Map<String, Line> lines = new LinkedHashMap<>();
    private final Map<String, Long> hiddenOnLoad = new java.util.HashMap<>(); // saved answers, for lines raised again after a load

    /**
     * A line kept while {@code valid} holds (the mod's triggerInteraction: a line already there stays as it is, its
     * answer too); nothing is raised while it doesn't. A line dropped and raised again starts unanswered, as the mod's.
     */
    public void raise(String text, Priority priority, BooleanSupplier valid) {
        if (!valid.getAsBoolean() || lines.containsKey(text)) return;
        Line l = new Line(text, priority, valid);
        Long until = hiddenOnLoad.remove(text);
        if (until != null) l.hiddenUntil = until;
        lines.put(text, l);
    }

    /** A line kept until a player answers it with "I will work on it" or "Don't mention it again". */
    public void notice(String text, Priority priority) {
        lines.putIfAbsent(text, new Line(text, priority, null));
    }

    /** Drops lines whose condition no longer holds (the mod checks them in its citizen data tick). */
    public void check() {
        lines.values().removeIf(l -> !l.valid());
    }

    /** The lines players can see now, the most urgent first. */
    public List<Line> visible(long now) {
        List<Line> out = new ArrayList<>();
        for (Line l : lines.values()) if (l.hiddenUntil <= now && l.valid()) out.add(l);
        out.sort(Comparator.comparing((Line l) -> l.priority).reversed());
        return out;
    }

    /** The most urgent visible line's priority, or null with none: what its head shows. */
    public Priority top(long now) {
        List<Line> v = visible(now);
        return v.isEmpty() ? null : v.getFirst().priority;
    }

    /** Answers the line with this text, if it is still there (a dialog may outlive the copy it was shown). */
    public void answer(String text, Answer a, long now) {
        Line l = lines.get(text);
        if (l == null) return;
        l.hiddenUntil = now + a.hides;
        if (a == Answer.OKAY || a == Answer.IGNORE) l.answered = true;
    }

    /**
     * What a restart must keep (the mod saves its interactions): lines still hidden at game time {@code now}, by their
     * text and until when ("hidden;until;text"), and unanswered notifications ("notice;priority;until;text"). Lines
     * held by a condition are raised again by their cause after a load and pick their answer up then.
     */
    public List<String> save(long now) {
        List<String> out = new ArrayList<>();
        for (Line l : lines.values()) {
            if (l.valid == null && !l.answered) out.add("notice;" + l.priority + ";" + l.hiddenUntil + ";" + l.text);
            else if (l.valid != null && l.hiddenUntil > now) out.add("hidden;" + l.hiddenUntil + ";" + l.text);
        }
        hiddenOnLoad.forEach((text, until) -> { if (until > now) out.add("hidden;" + until + ";" + text); }); // not raised again yet
        return out;
    }

    public void load(List<String> saved) {
        for (String s : saved) {
            String[] p = s.split(";", s.startsWith("notice;") ? 4 : 3);
            try {
                if (p[0].equals("notice") && p.length == 4) {
                    Line l = new Line(p[3], Priority.valueOf(p[1]), null);
                    l.hiddenUntil = Long.parseLong(p[2]);
                    lines.put(l.text, l);
                } else if (p[0].equals("hidden") && p.length == 3) hiddenOnLoad.put(p[2], Long.parseLong(p[1]));
            } catch (IllegalArgumentException e) { /* a line from a newer version: skipped */ }
        }
    }
}

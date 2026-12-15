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
 * answered with the first or third of those (ours: then stays hidden for that answer's time, so the next time its cause
 * comes up doesn't bring it straight back; the mod drops it and raises it again). Answering one of the hut's requests
 * hides its other requests for {@link #REQUEST_GAP} (ours: the mod shows each in turn). Answers, unanswered
 * notifications and that gap are saved (see {@link #save}).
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

    /** How long answering one request line hides the others (ours: a player sees them in the hut's menu and chest). */
    static final long REQUEST_GAP = 20L * 60 * 5;

    public static final class Line {
        public final String text;
        public final Priority priority;
        private final BooleanSupplier valid; // null: a notification, kept until answered
        private long hiddenUntil;
        private boolean answered;
        private boolean request;

        private Line(String text, Priority priority, BooleanSupplier valid) {
            this.text = text;
            this.priority = priority;
            this.valid = valid;
        }

        private boolean valid() {
            return valid == null || valid.getAsBoolean();
        }

        private boolean shown(long now) {
            return hiddenUntil <= now && !(valid == null && answered) && valid();
        }
    }

    private final Map<String, Line> lines = new LinkedHashMap<>();
    private final Map<String, Long> hiddenOnLoad = new java.util.HashMap<>(); // saved answers, for lines raised again after a load
    private long requestsHiddenUntil;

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

    /** A line for one thing its hut waits on a player for (the mod's request lines, pending): one shown at a time. */
    public void request(String text, BooleanSupplier valid) {
        raise(text, Priority.PENDING, valid);
        Line l = lines.get(text);
        if (l != null) l.request = true;
    }

    /** A line kept until a player answers it with "I will work on it" or "Don't mention it again". */
    public void notice(String text, Priority priority) {
        if (lines.containsKey(text)) return; // answered: hidden for its answer's time, not raised again
        Line l = new Line(text, priority, null);
        Long until = hiddenOnLoad.remove(text);
        if (until != null) { l.hiddenUntil = until; l.answered = true; }
        lines.put(text, l);
    }

    /** Drops lines whose condition no longer holds (the mod checks them in its citizen data tick), and answered notifications whose time is up. */
    public void check(long now) {
        lines.values().removeIf(l -> !l.valid() || l.valid == null && l.answered && l.hiddenUntil <= now);
    }

    /** The lines players can see now, the most urgent first. */
    public List<Line> visible(long now) {
        List<Line> out = new ArrayList<>();
        for (Line l : lines.values()) if (l.shown(now) && !(l.request && now < requestsHiddenUntil)) out.add(l);
        out.sort(Comparator.comparing((Line l) -> l.priority).reversed().thenComparingLong(l -> l.hiddenUntil)); // never answered first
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
        if (l.request) requestsHiddenUntil = now + REQUEST_GAP;
    }

    /**
     * What a restart must keep (the mod saves its interactions): lines still hidden at game time {@code now}, by their
     * text and until when ("hidden;until;text"), unanswered notifications ("notice;priority;until;text") and when its
     * requests show again ("requests;until"). Lines are raised again by their cause after a load and pick their answer up then.
     */
    public List<String> save(long now) {
        List<String> out = new ArrayList<>();
        for (Line l : lines.values()) {
            if (l.valid == null && !l.answered) out.add("notice;" + l.priority + ";" + l.hiddenUntil + ";" + l.text);
            else if (l.hiddenUntil > now) out.add("hidden;" + l.hiddenUntil + ";" + l.text);
        }
        if (requestsHiddenUntil > now) out.add("requests;" + requestsHiddenUntil);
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
                else if (p[0].equals("requests") && p.length == 2) requestsHiddenUntil = Long.parseLong(p[1]);
            } catch (IllegalArgumentException e) { /* a line from a newer version: skipped */ }
        }
    }
}

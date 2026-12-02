import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import speedrun.core.engine.Engine;
import speedrun.core.engine.EngineState;
import speedrun.core.model.Route;
import speedrun.core.model.Split;
import speedrun.core.model.Step;
import speedrun.core.quest.QuestInfo;
import speedrun.core.timing.PaceTracker;
import speedrun.core.timing.RunRecords;
import speedrun.core.timing.Ticks;

/**
 * The optional canvas overlay: a narrow (225-250 px) vertical stack of cards drawn on the canvas.
 * Layout runs first (collecting draw steps and the total height), then the background is filled
 * and the steps drawn, so nothing ever overflows sideways: every text is fitted or wrapped.
 */
public final class SpeedrunOverlay extends Overlay {
    private static final int PAD = 8;
    private static final int GAP = 6;

    private static final Color BG = new Color(18, 20, 24, 232);
    private static final Color CARD = new Color(32, 35, 41, 240);
    private static final Color LINE = new Color(58, 62, 70);
    private static final Color TEXT = new Color(232, 232, 236);
    private static final Color MUTED = new Color(146, 152, 164);
    private static final Color GREEN = new Color(84, 204, 122);
    private static final Color YELLOW = new Color(242, 201, 76);
    private static final Color RED = new Color(236, 92, 82);
    private static final Color ORANGE = new Color(243, 152, 62);
    private static final Color DIAMOND = new Color(112, 204, 255);
    private static final Color PURPLE = new Color(180, 142, 255);

    private static final Font SMALL = new Font("Dialog", Font.PLAIN, 10);
    private static final Font BODY = new Font("Dialog", Font.PLAIN, 11);
    private static final Font BOLD = new Font("Dialog", Font.BOLD, 11);
    private static final Font TITLE = new Font("Dialog", Font.BOLD, 12);
    private static final Font BIG = new Font("Dialog", Font.BOLD, 20);

    private final Main main;
    private final List<Consumer<Graphics2D>> ops = new ArrayList<>();
    private Graphics2D g;
    private int w;
    private int y;

    public SpeedrunOverlay(Main main) {
        this.main = main;
        setPosition(OverlayPosition.TOP_RIGHT);
        setLayer(OverlayLayer.ABOVE_WIDGETS);
    }

    @Override
    public Dimension render(Graphics2D graphics) {
        if (!main.config().showPanel()) return null;
        g = graphics;
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        w = main.config().panelWidth();
        ops.clear();
        y = PAD;

        Engine e = main.engine();
        header(e);
        if (e == null) {
            message(main.loadError() == null ? "No route loaded" : main.loadError(), RED);
        } else {
            paceCard(e);
            stepCard(e);
            checklist(e);
            splits(e);
            footer(e);
        }
        int height = y + PAD - GAP;
        g.setColor(BG);
        g.fillRoundRect(0, 0, w, height, 10, 10);
        g.setColor(LINE);
        g.drawRoundRect(0, 0, w - 1, height - 1, 10, 10);
        for (Consumer<Graphics2D> op : ops) op.accept(g);
        return new Dimension(w, height);
    }

    // ================================================================ sections

    private void header(Engine e) {
        QuestInfo q = main.questInfo();
        EngineState st = e == null ? EngineState.IDLE : e.state();
        int top = y;
        text("QUEST SPEEDRUN", PAD, top, SMALL, MUTED);
        badgeRight(st.name(), stateColor(st), top - 1);
        y = top + 15;
        String name = q == null ? "?" : q.name;
        String cutoff = q == null ? "" : Ticks.clockOfSeconds(q.diamondSeconds);
        int cw = width(cutoff, BOLD) + 14;
        text(fit(name, TITLE, inner() - cw - 4), PAD, y, TITLE, TEXT);
        diamondIcon(w - PAD - cw + 4, y + 7, 4, DIAMOND);
        text(cutoff, w - PAD - width(cutoff, BOLD), y, BOLD, DIAMOND);
        y += 17;

        // Controls: what the Scripter settings page has switched on.
        boolean running = e != null && e.isActive() && !e.isPaused();
        boolean paused = e != null && e.isPaused();
        int x = PAD;
        x = chip("RUN", x, y, running, GREEN) + 4;
        x = chip("PAUSE", x, y, paused, YELLOW) + 4;
        chip("STOP", x, y, e == null || !e.isActive(), MUTED);
        y += 17;
        x = PAD;
        x = chip("DRY RUN", x, y, main.config().dryRun(), DIAMOND) + 4;
        x = chip("AUTO-RESET", x, y, main.config().autoReset(), ORANGE) + 4;
        y += 17;
        text("controls: Quest Speedrun side panel", PAD, y, SMALL, MUTED);
        y += 13 + GAP;
    }

    private void paceCard(Engine e) {
        PaceTracker p = e.pace();
        RunRecords rec = e.records();
        long now = e.now();
        int top = cardStart();
        int el = p.elapsed(now);
        String clock = Ticks.clockTenths(el);
        PaceTracker.Pace pace = p.started() ? p.pace(now, rec) : null;
        Color pc = paceColor(pace);
        text(clock, PAD + 6, y, BIG, p.started() ? TEXT : MUTED);
        String ticks = el + "t";
        String of = "/ " + p.cutoff() + "t";
        text(ticks, w - PAD - 6 - width(ticks, BOLD), y + 1, BOLD, TEXT);
        diamondIcon(w - PAD - 6 - width(of, SMALL) - 8, y + 20, 3, DIAMOND);
        text(of, w - PAD - 6 - width(of, SMALL), y + 14, SMALL, DIAMOND);
        y += 28;

        // Progress bar: elapsed vs cutoff, with split target marks.
        int bx = PAD + 6;
        int bw = inner() - 12;
        int by = y;
        final double frac = Math.min(1.0, el / (double) Math.max(1, p.cutoff()));
        final int[] marks = new int[p.splitCount()];
        for (int k = 0; k < marks.length; k++) marks[k] = (int) Math.round(bw * Math.min(1.0, p.target(k) / (double) Math.max(1, p.cutoff())));
        ops.add(gr -> {
            gr.setColor(LINE);
            gr.fillRoundRect(bx, by, bw, 6, 6, 6);
            gr.setColor(pc);
            gr.fillRoundRect(bx, by, (int) Math.round(bw * frac), 6, 6, 6);
            gr.setColor(new Color(255, 255, 255, 120));
            for (int m : marks) gr.drawLine(bx + m, by - 1, bx + m, by + 6);
        });
        y += 12;

        String label = pace == null ? "READY" : paceLabel(pace);
        int live = p.started() ? p.liveDelta(now) : 0;
        int lx = badge(label, PAD + 6, y, pc);
        if (p.started()) {
            text(fit(Ticks.delta(live) + " vs Diamond", BODY, w - PAD - 6 - lx - 6), lx + 6, y + 1, BODY, deltaColor(live));
        }
        y += 16;
        Integer pbd = p.started() ? p.liveDeltaPb(now, rec) : null;
        String pbLine = "vs PB " + (pbd == null ? "-" : Ticks.delta(pbd));
        text(fit(pbLine, SMALL, inner() - 12), PAD + 6, y, SMALL, pbd == null ? MUTED : deltaColor(pbd));
        String proj = p.started() && !p.finished() ? "proj " + Ticks.clock(p.projectedFinish(now)) : "";
        text(proj, w - PAD - 6 - width(proj, SMALL), y, SMALL, MUTED);
        y += 14;

        int split = Math.min(e.currentSplit(), Math.max(0, p.splitCount() - 1));
        Route r = e.route();
        if (!r.splits.isEmpty()) {
            String right = p.started() && !p.finished()
                    ? Ticks.clock(p.activeSplitElapsed(now)) + " / " + Ticks.clock(p.targetSegment(split))
                    : "seg " + Ticks.clock(p.targetSegment(split));
            int rw = width(right, SMALL);
            String left = "Split " + (split + 1) + "/" + r.splits.size() + " \u00b7 " + r.splits.get(split).name;
            text(fit(left, SMALL, inner() - 12 - rw - 6), PAD + 6, y, SMALL, TEXT);
            text(right, w - PAD - 6 - rw, y, SMALL, MUTED);
            y += 14;
        }
        cardEnd(top);
    }

    private void stepCard(Engine e) {
        int top = cardStart();
        EngineState st = e.state();
        int bx = badge(st.name(), PAD + 6, y, stateColor(st));
        String count = e.stepIndex() < 0 ? e.stepCount() + " steps"
                : "step " + (e.stepIndex() + 1) + "/" + e.stepCount() + (e.attempt() > 0 ? " \u00b7 try " + (e.attempt() + 1) : "");
        text(fit(count, SMALL, w - PAD - 6 - bx - 6), w - PAD - 6 - width(fit(count, SMALL, w - PAD - 6 - bx - 6), SMALL), y + 1, SMALL, MUTED);
        y += 17;
        Step s = e.currentStep();
        String instruction = s != null ? s.title()
                : st == EngineState.LAUNCH ? "Setting up the speedrun"
                : st == EngineState.SETUP ? "Checking requirements" : e.lastResult().isEmpty() ? "Press Start on the side panel" : e.lastResult();
        for (String line : wrap(instruction, BOLD, inner() - 12, 3)) {
            text(line, PAD + 6, y, BOLD, TEXT);
            y += 13;
        }
        String status = e.isPaused() && !e.pausedReason().isEmpty() ? e.pausedReason() : e.actionStatus();
        if (status != null && !status.isEmpty()) {
            for (String line : wrap(status, SMALL, inner() - 12, 2)) {
                text(line, PAD + 6, y, SMALL, e.isPaused() ? YELLOW : MUTED);
                y += 12;
            }
        }
        List<Engine.Check> checks = e.checks();
        int shown = 0;
        for (Engine.Check c : checks) {
            if (shown == 3) {
                text("+" + (checks.size() - 3) + " more checks", PAD + 18, y, SMALL, MUTED);
                y += 12;
                break;
            }
            mark(c.ok, PAD + 6, y + 2);
            text(fit(c.label, SMALL, inner() - 24), PAD + 18, y, SMALL, c.ok ? GREEN : MUTED);
            y += 12;
            shown++;
        }
        cardEnd(top);
    }

    private void checklist(Engine e) {
        if (e.route().requirements.isEmpty()) return;
        if (e.requirements().isEmpty()) e.updateReqs(main.view());
        List<Engine.ReqStatus> reqs = e.requirements();
        int top = cardStart();
        int met = 0;
        for (Engine.ReqStatus r : reqs) if (r.met) met++;
        text("Items & teleports", PAD + 6, y, BOLD, TEXT);
        String c = met + "/" + reqs.size();
        text(c, w - PAD - 6 - width(c, SMALL), y + 1, SMALL, met == reqs.size() ? GREEN : YELLOW);
        y += 15;
        int shown = 0;
        for (Engine.ReqStatus r : reqs) {
            if (shown == 6) {
                text("+" + (reqs.size() - 6) + " more", PAD + 18, y, SMALL, MUTED);
                y += 12;
                break;
            }
            String right = r.carried + "/" + r.req.quantity + (r.banked > 0 ? " \u00b7 bank " + r.banked : r.banked == 0 ? " \u00b7 bank 0" : "");
            if ("equipped".equals(r.req.where)) right = (r.met ? "worn" : "not worn");
            int rw = width(right, SMALL);
            mark(r.met, PAD + 6, y + 2);
            String name = (r.req.name != null ? r.req.name : "#" + r.req.id) + ("teleport".equals(r.req.kind) ? " (tele)" : "");
            text(fit(name, SMALL, inner() - 24 - rw - 6), PAD + 18, y, SMALL, r.met ? TEXT : YELLOW);
            text(right, w - PAD - 6 - rw, y, SMALL, MUTED);
            y += 12;
            shown++;
        }
        cardEnd(top);
    }

    private void splits(Engine e) {
        Route r = e.route();
        PaceTracker p = e.pace();
        RunRecords rec = e.records();
        long now = e.now();
        int n = r.splits.size();
        if (n == 0) return;
        int top = cardStart();
        text("Splits", PAD + 6, y, BOLD, TEXT);
        String hdr = "target   delta";
        text(hdr, w - PAD - 6 - width(hdr, SMALL), y + 1, SMALL, MUTED);
        y += 15;
        int rows = Math.min(n, main.config().splitRows());
        int active = p.started() ? Math.min(p.splitsDone(), n - 1) : 0;
        // Auto-scroll: keep the active split second from the top while there's room below.
        int first = Math.max(0, Math.min(active - 1, n - rows));
        if (first > 0) {
            text(first + " earlier split(s)", PAD + 18, y, SMALL, MUTED);
            y += 11;
        }
        int deltaCol = w - PAD - 6;
        int targetCol = deltaCol - 44;
        for (int k = first; k < first + rows; k++) {
            Split s = r.splits.get(k);
            boolean done = p.actual(k) >= 0;
            boolean isActive = p.started() && !p.finished() && k == p.splitsDone();
            int rowY = y;
            if (isActive) {
                ops.add(gr -> {
                    gr.setColor(new Color(255, 255, 255, 18));
                    gr.fillRect(PAD + 2, rowY - 1, w - 2 * PAD - 4, 13);
                });
            }
            if (done) mark(true, PAD + 6, y + 2);
            else if (isActive) triangle(PAD + 7, y + 2, YELLOW);
            String target = Ticks.clock(p.target(k)) + ("estimated".equals(s.targetSource) ? "~" : "");
            String delta = "";
            Color dc = MUTED;
            if (done) {
                int d = p.deltaVsTarget(k);
                delta = Ticks.deltaShort(d);
                dc = deltaColor(d);
                Integer best = rec.bestSegment(k);
                if (best != null && p.segment(k) <= best && !e.isResumed()) dc = new Color(255, 214, 90); // gold: best segment
            } else if (isActive) {
                int d = p.liveDelta(now);
                delta = Ticks.deltaShort(d);
                dc = deltaColor(d);
            }
            int nameMax = targetCol - width(target, SMALL) - (PAD + 18) - 4;
            text(fit(s.name, SMALL, nameMax), PAD + 18, y, isActive ? BOLD : SMALL, done || isActive ? TEXT : MUTED);
            text(target, targetCol - width(target, SMALL), y, SMALL, MUTED);
            text(delta, deltaCol - width(delta, SMALL), y, SMALL, dc);
            y += 13;
        }
        int below = n - (first + rows);
        if (below > 0) {
            text(below + " more split(s)", PAD + 18, y, SMALL, MUTED);
            y += 11;
        }
        cardEnd(top);
    }

    private void footer(Engine e) {
        RunRecords rec = e.records();
        Integer sob = rec.sumOfBest();
        String stats = "Att " + rec.attempts + " \u00b7 Diamonds " + rec.diamonds
                + " \u00b7 PB " + (rec.pbTicks == null ? "-" : Ticks.clock(rec.pbTicks))
                + " \u00b7 SoB " + (sob == null ? "-" : Ticks.clock(sob));
        for (String line : wrap(stats, SMALL, inner(), 2)) {
            text(line, PAD, y, SMALL, TEXT);
            y += 12;
        }
        int lines = main.config().logLines();
        if (lines > 0) {
            int ly = y + 2;
            ops.add(gr -> {
                gr.setColor(LINE);
                gr.drawLine(PAD, ly, w - PAD, ly);
            });
            y += 5;
            for (String l : e.recentLog(lines)) {
                text(fit(l, SMALL, inner()), PAD, y, SMALL, l.contains("recover") || l.contains("fail") ? ORANGE : MUTED);
                y += 11;
            }
        }
        y += GAP;
    }

    private void message(String m, Color c) {
        for (String line : wrap(m, BODY, inner(), 4)) {
            text(line, PAD, y, BODY, c);
            y += 13;
        }
        y += GAP;
    }

    // ================================================================= helpers

    private int cardStart() {
        int top = y;
        ops.add(null); // placeholder for the card background, filled in cardEnd
        y += 6;
        return top;
    }

    private void cardEnd(int top) {
        int bottom = y + 2;
        int idx = ops.lastIndexOf(null);
        ops.set(idx, gr -> {
            gr.setColor(CARD);
            gr.fillRoundRect(PAD, top, w - 2 * PAD, bottom - top, 8, 8);
        });
        y = bottom + GAP;
    }

    private int inner() {
        return w - 2 * PAD;
    }

    private void text(String s, int x, int top, Font f, Color c) {
        if (s == null || s.isEmpty()) return;
        FontMetrics fm = g.getFontMetrics(f);
        int base = top + fm.getAscent();
        ops.add(gr -> {
            gr.setFont(f);
            gr.setColor(new Color(0, 0, 0, 160));
            gr.drawString(s, x + 1, base + 1);
            gr.setColor(c);
            gr.drawString(s, x, base);
        });
    }

    private int width(String s, Font f) {
        return s == null ? 0 : g.getFontMetrics(f).stringWidth(s);
    }

    /** text cut with "..." to fit max pixels. */
    private String fit(String s, Font f, int max) {
        if (s == null) return "";
        FontMetrics fm = g.getFontMetrics(f);
        if (fm.stringWidth(s) <= max) return s;
        String ell = "...";
        int end = s.length();
        while (end > 0 && fm.stringWidth(s.substring(0, end) + ell) > max) end--;
        return end <= 0 ? "" : s.substring(0, end) + ell;
    }

    /** Word wrap to max pixels, at most maxLines (the last one fitted). */
    private List<String> wrap(String s, Font f, int max, int maxLines) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        FontMetrics fm = g.getFontMetrics(f);
        String[] words = s.split("\\s+");
        StringBuilder line = new StringBuilder();
        int k = 0;
        while (k < words.length) {
            String candidate = line.length() == 0 ? words[k] : line + " " + words[k];
            if (fm.stringWidth(candidate) <= max || line.length() == 0) {
                line.setLength(0);
                line.append(candidate);
                k++;
            } else {
                out.add(line.toString());
                line.setLength(0);
                if (out.size() == maxLines - 1) break;
            }
        }
        StringBuilder rest = new StringBuilder(line);
        for (; k < words.length; k++) rest.append(rest.length() == 0 ? "" : " ").append(words[k]);
        if (rest.length() > 0) out.add(fit(rest.toString(), f, max));
        for (int i = 0; i < out.size(); i++) out.set(i, fit(out.get(i), f, max));
        return out;
    }

    /** A filled pill; returns its right edge. */
    private int badge(String label, int x, int top, Color c) {
        int bw = width(label, SMALL) + 10;
        FontMetrics fm = g.getFontMetrics(SMALL);
        int base = top + fm.getAscent() + 1;
        ops.add(gr -> {
            gr.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 60));
            gr.fillRoundRect(x, top, bw, 14, 8, 8);
            gr.setColor(c);
            gr.drawRoundRect(x, top, bw - 1, 13, 8, 8);
            gr.setFont(SMALL);
            gr.drawString(label, x + 5, base);
        });
        return x + bw;
    }

    private void badgeRight(String label, Color c, int top) {
        badge(label, w - PAD - (width(label, SMALL) + 10), top, c);
    }

    /** An outlined chip, lit when on; returns its right edge. */
    private int chip(String label, int x, int top, boolean on, Color c) {
        int cw = width(label, SMALL) + 10;
        if (x + cw > w - PAD) return x; // never overflow
        FontMetrics fm = g.getFontMetrics(SMALL);
        int base = top + fm.getAscent() + 1;
        ops.add(gr -> {
            if (on) {
                gr.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 70));
                gr.fillRoundRect(x, top, cw, 14, 8, 8);
            }
            gr.setColor(on ? c : LINE);
            gr.drawRoundRect(x, top, cw - 1, 13, 8, 8);
            gr.setFont(SMALL);
            gr.setColor(on ? TEXT : MUTED);
            gr.drawString(label, x + 5, base);
        });
        return x + cw;
    }

    private void mark(boolean ok, int x, int top) {
        ops.add(gr -> {
            gr.setStroke(new BasicStroke(1.6f));
            if (ok) {
                gr.setColor(GREEN);
                gr.drawLine(x, top + 4, x + 3, top + 7);
                gr.drawLine(x + 3, top + 7, x + 8, top + 1);
            } else {
                gr.setColor(RED);
                gr.drawLine(x + 1, top + 1, x + 7, top + 7);
                gr.drawLine(x + 7, top + 1, x + 1, top + 7);
            }
            gr.setStroke(new BasicStroke(1f));
        });
    }

    private void triangle(int x, int top, Color c) {
        ops.add(gr -> {
            Polygon p = new Polygon(new int[] {x, x + 6, x}, new int[] {top, top + 4, top + 8}, 3);
            gr.setColor(c);
            gr.fillPolygon(p);
        });
    }

    private void diamondIcon(int cx, int cy, int r, Color c) {
        ops.add(gr -> {
            Polygon p = new Polygon(new int[] {cx, cx + r, cx, cx - r}, new int[] {cy - r, cy, cy + r, cy}, 4);
            gr.setColor(c);
            gr.fillPolygon(p);
        });
    }

    static Color stateColor(EngineState s) {
        switch (s) {
            case LAUNCH:
            case SETUP: return new Color(140, 170, 210);
            case PATHING: return DIAMOND;
            case INTERACTING: return GREEN;
            case DIALOGUE: return PURPLE;
            case WAITING_STATE: return YELLOW;
            case RECOVERING: return ORANGE;
            case PAUSED: return new Color(190, 190, 190);
            case FINISHED: return DIAMOND;
            case FAILED: return RED;
            default: return MUTED;
        }
    }

    static Color paceColor(PaceTracker.Pace p) {
        if (p == null) return MUTED;
        switch (p) {
            case AHEAD: return GREEN;
            case ON_PACE: return YELLOW;
            case BEHIND: return ORANGE;
            case FINISHED_DIAMOND: return DIAMOND;
            default: return RED;
        }
    }

    static String paceLabel(PaceTracker.Pace p) {
        switch (p) {
            case ON_PACE: return "ON PACE";
            case FINISHED_DIAMOND: return "DIAMOND";
            case FINISHED: return "NO DIAMOND";
            case LOST: return "OUT OF REACH";
            default: return p.name();
        }
    }

    static Color deltaColor(int d) {
        if (d < 0) return GREEN;
        if (d == 0) return TEXT;
        return d <= PaceTracker.BAND ? YELLOW : RED;
    }
}

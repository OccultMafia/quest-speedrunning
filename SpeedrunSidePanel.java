import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;

import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ScrollPaneConstants;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;

import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import speedrun.core.engine.EngineState;
import speedrun.core.timing.PaceTracker;
import speedrun.core.timing.Ticks;

/**
 * The docked RuneLite side panel (225 px). Everything here runs on the Swing thread: it reads
 * the {@link UiSnapshot} the script publishes each tick and sends button presses to the client
 * thread through {@link Main#command}. It never touches the engine directly.
 */
public final class SpeedrunSidePanel extends PluginPanel {
    /** Text width inside a card, for wrapping HTML labels. */
    private static final int TEXT_W = 178;

    static final Color GREEN = new Color(84, 204, 122);
    static final Color YELLOW = new Color(242, 201, 76);
    static final Color RED = new Color(236, 92, 82);
    static final Color ORANGE = new Color(243, 152, 62);
    static final Color DIAMOND = new Color(112, 204, 255);
    static final Color PURPLE = new Color(180, 142, 255);
    static final Color MUTED = new Color(146, 152, 164);
    static final Color GOLD = new Color(255, 214, 90);

    private final Main main;
    private final Timer timer;
    private boolean updating;

    // Header.
    private final JComboBox<QuestChoice> quest = new JComboBox<>(QuestChoice.values());
    private final JLabel routeInfo = small("");
    private final JButton start = button("Start");
    private final JButton pause = button("Pause");
    private final JButton stop = button("Stop");
    private final JButton stepOnce = button("Step");
    private final JButton advance = button("Advance");
    private final JButton resumeState = button("From state");
    private final JButton reset = button("Reset");
    private final JCheckBox dryRun = check("Dry run");
    private final JCheckBox autoReset = check("Auto-reset");

    // Cards.
    private final PaceView paceView = new PaceView();
    private final JLabel stateBadge = new JLabel();
    private final JLabel stepCount = small("");
    private final JLabel instruction = new JLabel();
    private final JLabel status = small("");
    private final JPanel checks = column();
    private final JLabel reqHeader = bold("Items & teleports");
    private final JLabel reqCount = small("");
    private final JPanel reqs = column();
    private final SplitsView splitsView = new SplitsView();
    private final JScrollPane splitsScroll = new JScrollPane(splitsView);
    private final JLabel stats = small("");
    private final JLabel[] logLines = {small(""), small(""), small(""), small("")};

    // Compiler.
    private final JTextField url = new JTextField();
    private final JButton compileUrl = button("Compile URL");
    private final JButton compileFile = button("Compile file...");
    private final JButton selfTests = button("Self-tests");
    private final JButton dumpCache = button("Dump game cache");
    private final JLabel compileResult = small("");

    private String reqSignature = "";
    private String checkSignature = "";
    private int lastActiveSplit = -2;

    public SpeedrunSidePanel(Main main) {
        super();
        this.main = main;
        setBackground(ColorScheme.DARK_GRAY_COLOR);

        add(headerCard());
        add(card(paceView));
        add(stepCard());
        add(reqCard());
        add(splitsCard());
        add(footerCard());
        add(compilerCard());

        quest.addActionListener(e -> {
            if (!updating && quest.getSelectedItem() != null) main.setQuest((QuestChoice) quest.getSelectedItem());
        });
        dryRun.addActionListener(e -> {
            if (!updating) main.setOption("dryRun", dryRun.isSelected());
        });
        autoReset.addActionListener(e -> {
            if (!updating) main.setOption("autoReset", autoReset.isSelected());
        });
        start.addActionListener(e -> main.command(Main.Cmd.START));
        pause.addActionListener(e -> main.command(Main.Cmd.PAUSE_TOGGLE));
        stop.addActionListener(e -> main.command(Main.Cmd.STOP));
        reset.setToolTipText("Stop this run, reset the quest's speedrun (Abandon, then \"Yes, and reset it.\") and start again");
        reset.addActionListener(e -> main.command(Main.Cmd.RESET));
        stepOnce.addActionListener(e -> main.command(Main.Cmd.STEP_ONCE));
        advance.addActionListener(e -> main.command(Main.Cmd.ADVANCE));
        resumeState.addActionListener(e -> main.command(Main.Cmd.RESUME_FROM_STATE));
        selfTests.addActionListener(e -> main.command(Main.Cmd.SELF_TESTS));
        dumpCache.setToolTipText("Index item, NPC and object definitions for Claude (about 30 s)");
        dumpCache.addActionListener(e -> main.command(Main.Cmd.DUMP_CACHE));
        compileUrl.addActionListener(e -> {
            String u = url.getText().trim();
            if (u.isEmpty()) {
                showCompileResult("Paste a guide URL first.", YELLOW);
                return;
            }
            showCompileResult("Fetching and compiling...", MUTED);
            main.compileGuide(u, true);
        });
        compileFile.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(main.guidesDir());
            fc.setFileFilter(new FileNameExtensionFilter("Guide pages (*.html, *.htm)", "html", "htm"));
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                showCompileResult("Compiling " + fc.getSelectedFile().getName() + "...", MUTED);
                main.compileGuide(fc.getSelectedFile().getAbsolutePath(), false);
            }
        });

        timer = new Timer(200, e -> refresh());
        timer.start();
    }

    public void dispose() {
        timer.stop();
    }

    /** Called on the Swing thread when a compile finishes. */
    public void showCompileResult(String text, Color color) {
        compileResult.setText(html(text));
        compileResult.setForeground(color);
    }

    // ================================================================= layout

    private JPanel headerCard() {
        JPanel p = column();
        JLabel title = new JLabel("Quest Speedrun");
        title.setFont(FontManager.getRunescapeBoldFont());
        title.setForeground(Color.WHITE);
        p.add(row(title, null));
        quest.setFocusable(false);
        quest.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
        p.add(quest);
        p.add(routeInfo);
        p.add(grid(3, start, pause, stop));
        p.add(grid(3, stepOnce, advance, resumeState));
        p.add(grid(1, reset));
        p.add(grid(2, dryRun, autoReset));
        return card(p);
    }

    private JPanel stepCard() {
        JPanel p = column();
        stateBadge.setOpaque(true);
        stateBadge.setFont(FontManager.getRunescapeSmallFont());
        stateBadge.setBorder(new EmptyBorder(1, 5, 1, 5));
        p.add(row(stateBadge, stepCount));
        instruction.setForeground(Color.WHITE);
        instruction.setFont(FontManager.getRunescapeBoldFont());
        p.add(instruction);
        p.add(status);
        p.add(checks);
        return card(p);
    }

    private JPanel reqCard() {
        JPanel p = column();
        p.add(row(reqHeader, reqCount));
        p.add(reqs);
        return card(p);
    }

    private JPanel splitsCard() {
        JPanel p = column();
        p.add(row(bold("Splits"), small("target   delta")));
        splitsScroll.setBorder(null);
        splitsScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        splitsScroll.getVerticalScrollBar().setPreferredSize(new Dimension(6, 0));
        splitsScroll.getViewport().setBackground(ColorScheme.DARKER_GRAY_COLOR);
        splitsScroll.setPreferredSize(new Dimension(TEXT_W, SplitsView.ROW_H * 6 + 2));
        p.add(splitsScroll);
        return card(p);
    }

    private JPanel footerCard() {
        JPanel p = column();
        stats.setForeground(Color.WHITE);
        p.add(stats);
        for (JLabel l : logLines) p.add(l);
        return card(p);
    }

    private JPanel compilerCard() {
        JPanel p = column();
        p.add(row(bold("Compile a guide"), null));
        url.setToolTipText("Guide page URL");
        url.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
        p.add(url);
        p.add(grid(2, compileUrl, compileFile));
        p.add(compileResult);
        p.add(grid(2, selfTests, dumpCache));
        return card(p);
    }

    // ================================================================ refresh

    private void refresh() {
        UiSnapshot s = main.snapshot();
        if (s == null) return;
        updating = true;
        try {
            QuestChoice cfg = main.config().quest();
            if (quest.getSelectedItem() != cfg) quest.setSelectedItem(cfg);
            quest.setEnabled(!s.active);
            dryRun.setSelected(s.dryRun);
            autoReset.setSelected(s.autoReset);
        } finally {
            updating = false;
        }
        if (s.loadError != null) {
            routeInfo.setText(html(s.loadError));
            routeInfo.setForeground(RED);
        } else if (s.hasEngine) {
            routeInfo.setText(html("Route v" + s.routeVersion + " (" + s.routeSource + ") \u00b7 " + s.stepCount + " steps"));
            routeInfo.setForeground(MUTED);
        }
        start.setEnabled(s.hasEngine && !s.active);
        resumeState.setEnabled(s.hasEngine && !s.active);
        reset.setEnabled(s.hasEngine);
        pause.setEnabled(s.active);
        pause.setText(s.paused ? "Resume" : "Pause");
        stop.setEnabled(s.active);
        stepOnce.setEnabled(s.active);
        advance.setEnabled(s.active);
        compileUrl.setEnabled(!s.active);
        compileFile.setEnabled(!s.active);

        paceView.set(s);

        Color sc = stateColor(s.state);
        stateBadge.setText(s.state.name());
        stateBadge.setForeground(sc);
        stateBadge.setBackground(new Color(sc.getRed(), sc.getGreen(), sc.getBlue(), 50));
        stepCount.setText(s.stepIndex < 0 ? s.stepCount + " steps"
                : "step " + (s.stepIndex + 1) + "/" + s.stepCount + (s.attempt > 0 ? " \u00b7 try " + (s.attempt + 1) : ""));
        instruction.setText(html(s.instruction));
        status.setText(html(s.status == null ? "" : s.status));
        status.setForeground(s.paused ? YELLOW : MUTED);

        String cs = signature(s.checks);
        if (!cs.equals(checkSignature)) {
            checkSignature = cs;
            rebuildLines(checks, s.checks, 4);
        }
        String rs = signature(s.requirements);
        if (!rs.equals(reqSignature)) {
            reqSignature = rs;
            rebuildLines(reqs, s.requirements, 10);
            int met = 0;
            for (UiSnapshot.Line l : s.requirements) if (l.ok) met++;
            reqCount.setText(s.requirements.isEmpty() ? "none" : met + "/" + s.requirements.size());
            reqCount.setForeground(met == s.requirements.size() ? GREEN : YELLOW);
        }

        splitsView.set(s.splits);
        int active = -1;
        for (int k = 0; k < s.splits.size(); k++) if (s.splits.get(k).active) active = k;
        if (active != lastActiveSplit) {
            lastActiveSplit = active;
            if (active >= 0) {
                // Keep the active split in view with one row of context above.
                int top = Math.max(0, (active - 1) * SplitsView.ROW_H);
                splitsView.scrollRectToVisible(new Rectangle(0, top, 10, SplitsView.ROW_H * 3));
            } else if (s.splits.isEmpty() || !s.started) {
                splitsView.scrollRectToVisible(new Rectangle(0, 0, 10, 10));
            }
        }

        stats.setText(html("Attempts " + s.attempts + " \u00b7 Diamonds " + s.diamonds
                + " \u00b7 PB " + (s.pbTicks == null ? "-" : Ticks.clock(s.pbTicks))
                + " \u00b7 SoB " + (s.sobTicks == null ? "-" : Ticks.clock(s.sobTicks))));
        List<String> log = s.log; // the last <= 4 lines, oldest first
        for (int k = 0; k < logLines.length; k++) {
            String line = k < log.size() ? log.get(k) : "";
            logLines[k].setText(line);
            logLines[k].setToolTipText(line.isEmpty() ? null : line);
            logLines[k].setForeground(line.contains("recover") || line.contains("fail") ? ORANGE : MUTED);
        }
    }

    private static String signature(List<UiSnapshot.Line> lines) {
        StringBuilder b = new StringBuilder();
        for (UiSnapshot.Line l : lines) b.append(l.ok).append(l.text).append(l.detail).append('\n');
        return b.toString();
    }

    private void rebuildLines(JPanel into, List<UiSnapshot.Line> lines, int max) {
        into.removeAll();
        int n = 0;
        for (UiSnapshot.Line l : lines) {
            if (n++ == max) {
                into.add(small("+" + (lines.size() - max) + " more"));
                break;
            }
            JLabel mark = new JLabel(new MarkIcon(l.ok));
            JLabel text = small(l.text);
            text.setForeground(l.ok ? Color.WHITE : YELLOW);
            text.setToolTipText(l.text);
            JPanel r = new JPanel(new BorderLayout(4, 0));
            r.setOpaque(false);
            r.add(mark, BorderLayout.WEST);
            r.add(text, BorderLayout.CENTER);
            if (l.detail != null) {
                JLabel d = small(l.detail);
                r.add(d, BorderLayout.EAST);
            }
            r.setAlignmentX(LEFT_ALIGNMENT);
            into.add(r);
        }
        into.revalidate();
        into.repaint();
    }

    // ================================================================ widgets

    private static JPanel card(JComponent content) {
        JPanel c = new JPanel(new BorderLayout());
        c.setBackground(ColorScheme.DARKER_GRAY_COLOR);
        c.setBorder(new EmptyBorder(6, 7, 6, 7));
        c.add(content, BorderLayout.CENTER);
        return c;
    }

    private static JPanel column() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setOpaque(false);
        return p;
    }

    private static JPanel row(JComponent left, JComponent right) {
        JPanel r = new JPanel(new BorderLayout(4, 0));
        r.setOpaque(false);
        r.setBorder(new EmptyBorder(0, 0, 3, 0));
        r.add(left, BorderLayout.WEST);
        if (right != null) r.add(right, BorderLayout.EAST);
        r.setAlignmentX(LEFT_ALIGNMENT);
        r.setMaximumSize(new Dimension(Integer.MAX_VALUE, 22));
        return r;
    }

    private static JPanel grid(int cols, JComponent... cs) {
        JPanel g = new JPanel(new GridLayout(1, cols, 3, 0));
        g.setOpaque(false);
        g.setBorder(new EmptyBorder(3, 0, 0, 0));
        for (JComponent c : cs) g.add(c);
        g.setAlignmentX(LEFT_ALIGNMENT);
        g.setMaximumSize(new Dimension(Integer.MAX_VALUE, 27));
        return g;
    }

    private static JButton button(String text) {
        JButton b = new JButton(text);
        b.setFont(FontManager.getRunescapeSmallFont());
        b.setFocusable(false);
        b.setMargin(new java.awt.Insets(2, 2, 2, 2));
        return b;
    }

    private static JCheckBox check(String text) {
        JCheckBox c = new JCheckBox(text);
        c.setFont(FontManager.getRunescapeSmallFont());
        c.setOpaque(false);
        c.setFocusable(false);
        return c;
    }

    private static JLabel small(String text) {
        JLabel l = new JLabel(text);
        l.setFont(FontManager.getRunescapeSmallFont());
        l.setForeground(MUTED);
        l.setAlignmentX(LEFT_ALIGNMENT);
        return l;
    }

    private static JLabel bold(String text) {
        JLabel l = new JLabel(text);
        l.setFont(FontManager.getRunescapeBoldFont());
        l.setForeground(Color.WHITE);
        return l;
    }

    /** A wrapping label body, escaped, never wider than the card. */
    static String html(String text) {
        String t = text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        return "<html><body style='width:" + TEXT_W + "px'>" + t + "</body></html>";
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
        if (p == null) return "READY";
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
        if (d == 0) return Color.WHITE;
        return d <= PaceTracker.BAND ? YELLOW : RED;
    }

    /** The side panel's toolbar icon: a small diamond. */
    static BufferedImage icon() {
        BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(DIAMOND);
        g.fillPolygon(new Polygon(new int[] {8, 15, 8, 1}, new int[] {1, 7, 15, 7}, 4));
        g.setColor(new Color(255, 255, 255, 170));
        g.fillPolygon(new Polygon(new int[] {8, 11, 8, 5}, new int[] {3, 7, 9, 7}, 4));
        g.dispose();
        return img;
    }

    // ============================================================ components

    /** \u2713 / \u2717 drawn as lines (no font glyph needed). */
    static final class MarkIcon implements javax.swing.Icon {
        private final boolean ok;

        MarkIcon(boolean ok) {
            this.ok = ok;
        }

        @Override
        public void paintIcon(java.awt.Component c, Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setStroke(new BasicStroke(1.6f));
            if (ok) {
                g.setColor(GREEN);
                g.drawLine(x, y + 5, x + 3, y + 8);
                g.drawLine(x + 3, y + 8, x + 8, y + 2);
            } else {
                g.setColor(RED);
                g.drawLine(x + 1, y + 2, x + 7, y + 8);
                g.drawLine(x + 7, y + 2, x + 1, y + 8);
            }
            g.dispose();
        }

        @Override
        public int getIconWidth() {
            return 9;
        }

        @Override
        public int getIconHeight() {
            return 10;
        }
    }

    /** The Diamond pace card: big clock, tick count, progress bar with split marks, deltas. */
    static final class PaceView extends JComponent {
        private UiSnapshot s;

        PaceView() {
            setPreferredSize(new Dimension(TEXT_W, 92));
        }

        void set(UiSnapshot snapshot) {
            s = snapshot;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            if (s == null) return;
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth();
            Font big = FontManager.getRunescapeBoldFont().deriveFont(22f);
            Font small = FontManager.getRunescapeSmallFont();
            Font bold = FontManager.getRunescapeBoldFont();

            // Clock and ticks.
            g.setFont(big);
            g.setColor(s.started ? Color.WHITE : MUTED);
            g.drawString(Ticks.clockTenths(s.elapsedTicks), 0, 20);
            g.setFont(bold);
            String ticks = s.elapsedTicks + "t";
            g.setColor(Color.WHITE);
            g.drawString(ticks, w - width(g, ticks), 11);
            g.setFont(small);
            String of = "/ " + s.cutoffTicks + "t";
            if (s.quest != null) of = "/ " + s.cutoffTicks + "t \u00b7 " + Ticks.clockOfSeconds(s.quest.diamondSeconds);
            g.setColor(DIAMOND);
            g.drawString(of, w - width(g, of), 23);

            // Bar.
            int by = 29;
            Color pc = paceColor(s.pace);
            g.setColor(ColorScheme.MEDIUM_GRAY_COLOR);
            g.fillRoundRect(0, by, w, 7, 7, 7);
            double frac = Math.min(1.0, s.elapsedTicks / (double) Math.max(1, s.cutoffTicks));
            g.setColor(pc);
            g.fillRoundRect(0, by, (int) Math.round(w * frac), 7, 7, 7);
            g.setColor(new Color(255, 255, 255, 130));
            for (int t : s.splitTargets) {
                int x = (int) Math.round(w * Math.min(1.0, t / (double) Math.max(1, s.cutoffTicks)));
                g.drawLine(x, by - 1, x, by + 7);
            }

            // Pace badge + delta vs Diamond.
            int y = 42;
            String label = paceLabel(s.pace);
            g.setFont(small);
            int bw = width(g, label) + 10;
            g.setColor(new Color(pc.getRed(), pc.getGreen(), pc.getBlue(), 60));
            g.fillRoundRect(0, y, bw, 14, 8, 8);
            g.setColor(pc);
            g.drawRoundRect(0, y, bw - 1, 13, 8, 8);
            g.drawString(label, 5, y + 11);
            if (s.started) {
                String d = fit(g, Ticks.delta(s.liveDelta) + " vs Diamond", w - bw - 6);
                g.setColor(deltaColor(s.liveDelta));
                g.drawString(d, bw + 6, y + 11);
            }

            // PB delta + projection.
            y = 68;
            String pb = "vs PB " + (s.liveDeltaPb == null ? "-" : Ticks.delta(s.liveDeltaPb));
            g.setColor(s.liveDeltaPb == null ? MUTED : deltaColor(s.liveDeltaPb));
            String proj = s.started && !s.finished ? "proj " + Ticks.clock(s.projected) : "";
            g.drawString(fit(g, pb, w - width(g, proj) - 6), 0, y);
            g.setColor(MUTED);
            g.drawString(proj, w - width(g, proj), y);

            // Active split timer.
            y = 84;
            if (s.splitCount > 0) {
                String right = s.started && !s.finished
                        ? Ticks.clock(s.splitElapsed) + " / " + Ticks.clock(s.splitTarget)
                        : "seg " + Ticks.clock(s.splitTarget);
                String left = "Split " + (s.splitIndex + 1) + "/" + s.splitCount + " \u00b7 " + s.splitName;
                g.setColor(Color.WHITE);
                g.drawString(fit(g, left, w - width(g, right) - 6), 0, y);
                g.setColor(MUTED);
                g.drawString(right, w - width(g, right), y);
            }
            g.dispose();
        }
    }

    /** The splits list: name, Diamond target, delta; gold for a best segment. */
    static final class SplitsView extends JComponent {
        static final int ROW_H = 16;
        private List<UiSnapshot.SplitRow> rows = java.util.Collections.emptyList();

        void set(List<UiSnapshot.SplitRow> r) {
            boolean resize = r.size() != rows.size();
            rows = r;
            if (resize) {
                setPreferredSize(new Dimension(TEXT_W - 8, Math.max(1, rows.size()) * ROW_H));
                revalidate();
            }
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setFont(FontManager.getRunescapeSmallFont());
            int w = getWidth();
            int deltaCol = w - 2;
            int targetCol = deltaCol - 40;
            for (int k = 0; k < rows.size(); k++) {
                UiSnapshot.SplitRow r = rows.get(k);
                int top = k * ROW_H;
                int base = top + 12;
                if (r.active) {
                    g.setColor(new Color(255, 255, 255, 22));
                    g.fillRect(0, top, w, ROW_H);
                    g.setColor(YELLOW);
                    g.fillPolygon(new Polygon(new int[] {1, 7, 1}, new int[] {top + 4, top + 8, top + 12}, 3));
                } else if (r.done) {
                    new MarkIcon(true).paintIcon(this, g, 0, top + 3);
                }
                String target = Ticks.clock(r.targetTicks) + (r.estimated ? "~" : "");
                String delta = r.delta == null ? "" : Ticks.deltaShort(r.delta);
                g.setColor(r.done || r.active ? Color.WHITE : MUTED);
                g.drawString(fit(g, r.name, targetCol - width(g, target) - 18), 12, base);
                g.setColor(MUTED);
                g.drawString(target, targetCol - width(g, target), base);
                g.setColor(r.delta == null ? MUTED : r.bestSegment ? GOLD : deltaColor(r.delta));
                g.drawString(delta, deltaCol - width(g, delta), base);
            }
            g.dispose();
        }
    }

    static int width(Graphics2D g, String s) {
        return g.getFontMetrics().stringWidth(s);
    }

    static String fit(Graphics2D g, String s, int max) {
        FontMetrics fm = g.getFontMetrics();
        if (fm.stringWidth(s) <= max) return s;
        int end = s.length();
        while (end > 0 && fm.stringWidth(s.substring(0, end) + "...") > max) end--;
        return end <= 0 ? "" : s.substring(0, end) + "...";
    }
}

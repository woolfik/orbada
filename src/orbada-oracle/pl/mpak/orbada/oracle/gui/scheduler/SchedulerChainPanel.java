package pl.mpak.orbada.oracle.gui.scheduler;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import pl.mpak.orbada.oracle.OrbadaOraclePlugin;
import pl.mpak.sky.gui.mr.ModalResult;
import pl.mpak.sky.gui.swing.DarkTheme;
import pl.mpak.sky.gui.swing.MessageBox;
import pl.mpak.usedb.core.Database;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/**
 * ORBADA (1.3.12): zakladka "Diagram" chaina w widoku schedulera - graficzny podglad krokow i regul (jak w SQL
 * Developerze) ze stanem krokow wybranego uruchomienia (biezacego albo zakonczonego). Menu kroku: ponow krok,
 * oznacz jako wykonany (biezace uruchomienie), uruchom chain od kroku (nowe uruchomienie); zatrzymanie
 * uruchomienia. Biezace uruchomienie odswiezane co 3 s.
 */
class SchedulerChainPanel extends JPanel {

  private static final long serialVersionUID = 1L;

  private final static StringManager stringManager = StringManagerFactory.getStringManager(OrbadaOraclePlugin.class);

  private final Database database;
  private final JComboBox<Object> runs = new JComboBox<Object>();
  private final JButton stopButton;
  private final JLabel status = new JLabel(" ");
  private final Canvas canvas = new Canvas();
  private final Timer timer;
  private String owner;
  private String chain;
  private SchedulerChainGraph graph;
  private String user;
  /** klucz wybranego uruchomienia; "" - sama definicja, null - wybor domyslny (biezace albo ostatnie) */
  private String runKey;
  private SchedulerChainData.Run run;
  private boolean filling = false;
  private int generation = 0;
  private boolean loading = false;

  SchedulerChainPanel(Database database) {
    super(new BorderLayout());
    this.database = database;
    JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
    bar.add(new JLabel(msg("SchedChain-run")));
    runs.setPrototypeDisplayValue("RUN_CHAIN$_1234567890  -  CHAIN_STALLED  -  2026-12-31 23:59:59");
    runs.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        if (!filling) {
          Object o = runs.getSelectedItem();
          runKey = o instanceof SchedulerChainData.Run ? ((SchedulerChainData.Run) o).key() : "";
          reload();
        }
      }
    });
    bar.add(runs);
    bar.add(new JButton(new AbstractAction(msg("SchedChain-refresh"),
        pl.mpak.sky.gui.swing.ImageManager.getImage("/pl/mpak/res/icons/refresh16.gif")) {
      private static final long serialVersionUID = 1L;

      public void actionPerformed(ActionEvent e) {
        reload();
      }
    }));
    stopButton = new JButton(new AbstractAction(msg("SchedChain-stop"),
        pl.mpak.sky.gui.swing.ImageManager.getImage("/pl/mpak/res/icons/stop16.gif")) {
      private static final long serialVersionUID = 1L;

      public void actionPerformed(ActionEvent e) {
        stopRun();
      }
    });
    stopButton.setEnabled(false);
    bar.add(stopButton);
    add(bar, BorderLayout.NORTH);
    JScrollPane scroll = new JScrollPane(canvas);
    scroll.getVerticalScrollBar().setUnitIncrement(16);
    scroll.getHorizontalScrollBar().setUnitIncrement(16);
    add(scroll, BorderLayout.CENTER);
    status.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
    add(status, BorderLayout.SOUTH);
    timer = new Timer(3000, new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        if (run != null && run.isRunning() && isShowing() && !loading) {
          reload();
        }
      }
    });
    timer.start();
    status.setText(msg("SchedChain-none"));
  }

  static String msg(String key, Object... args) {
    String s = stringManager.getString(key);
    return args.length == 0 ? s : String.format(s, args);
  }

  /** Chain do pokazania (null - brak zaznaczenia) */
  void setChain(String owner, String chain) {
    if (eq(owner, this.owner) && eq(chain, this.chain) && graph != null) {
      return;
    }
    this.owner = owner;
    this.chain = chain;
    runKey = null;
    run = null;
    graph = null;
    canvas.revalidate();
    canvas.repaint();
    if (chain == null) {
      generation++;
      filling = true;
      runs.setModel(new DefaultComboBoxModel<Object>());
      filling = false;
      stopButton.setEnabled(false);
      status.setText(msg("SchedChain-none"));
      return;
    }
    reload();
  }

  /** Odswiezenie po akcji na chainie z listy (np. Uruchom) */
  void reloadSoon() {
    if (chain != null) {
      Timer t = new Timer(1500, new ActionListener() {
        public void actionPerformed(ActionEvent e) {
          runKey = null;
          reload();
        }
      });
      t.setRepeats(false);
      t.start();
    }
  }

  void dispose() {
    timer.stop();
    generation++;
  }

  SchedulerChainGraph getGraph() {
    return graph;
  }

  /** Wczytanie w tle: kroki i reguly, lista uruchomien, stan krokow wybranego uruchomienia */
  void reload() {
    if (chain == null) {
      return;
    }
    final int gen = ++generation;
    final String o = owner;
    final String c = chain;
    final String key = runKey;
    loading = true;
    if (graph == null) {
      status.setText(msg("SchedChain-loading"));
    }
    Thread thread = new Thread(new Runnable() {
      public void run() {
        SchedulerChainGraph g = null;
        List<SchedulerChainData.Run> list = null;
        SchedulerChainData.Run selected = null;
        String u = user;
        String error = null;
        try {
          Connection conn = database.getConnection();
          if (u == null) {
            u = SchedulerChainData.currentUser(conn);
          }
          g = SchedulerChainData.load(conn, o, c);
          list = SchedulerChainData.runs(conn, o, c);
          selected = select(list, key);
          SchedulerChainData.applyState(conn, g, selected, o, c);
        } catch (Exception ex) {
          error = ex.getMessage() == null ? ex.toString() : ex.getMessage();
        }
        final SchedulerChainGraph fg = g;
        final List<SchedulerChainData.Run> fl = list;
        final SchedulerChainData.Run fs = selected;
        final String fu = u;
        final String fe = error;
        SwingUtilities.invokeLater(new Runnable() {
          public void run() {
            if (gen != generation) {
              return;
            }
            loading = false;
            if (fe != null) {
              status.setText(fe);
              return;
            }
            user = fu;
            show(fg, fl, fs);
          }
        });
      }
    }, "orbada-chain-diagram");
    thread.setDaemon(true);
    thread.start();
  }

  /** Wybrane uruchomienie: wg klucza; domyslnie biezace, potem ostatnie zakonczone */
  static SchedulerChainData.Run select(List<SchedulerChainData.Run> list, String key) {
    if ("".equals(key)) {
      return null;
    }
    for (SchedulerChainData.Run r : list) {
      if (r.key().equals(key)) {
        return r;
      }
    }
    return list.isEmpty() ? null : list.get(0);
  }

  private void show(SchedulerChainGraph g, List<SchedulerChainData.Run> list, SchedulerChainData.Run selected) {
    graph = g;
    run = selected;
    filling = true;
    DefaultComboBoxModel<Object> model = new DefaultComboBoxModel<Object>();
    model.addElement(msg("SchedChain-definition"));
    for (SchedulerChainData.Run r : list) {
      model.addElement(r);
    }
    model.setSelectedItem(selected != null ? selected : model.getElementAt(0));
    runs.setModel(model);
    filling = false;
    stopButton.setEnabled(selected != null && selected.isRunning());
    canvas.layoutGraph();
    StringBuilder sb = new StringBuilder();
    sb.append(msg("SchedChain-status", g.steps().size(), countRules(g)));
    if (selected != null && "CHAIN_STALLED".equals(selected.state)) {
      sb.append("  ").append(msg("SchedChain-stalled"));
    } else if (selected != null) {
      Map<String, Integer> counts = g.stateCounts();
      sb.append("  ");
      for (Map.Entry<String, Integer> e : counts.entrySet()) {
        sb.append(e.getKey()).append(": ").append(e.getValue()).append("  ");
      }
    }
    if (!g.unparsed.isEmpty()) {
      sb.append("  ").append(msg("SchedChain-unparsed", String.join("; ", g.unparsed)));
    }
    status.setText(sb.toString());
    // pelny tekst, gdy pasek jest za waski
    status.setToolTipText(sb.toString());
  }

  private static int countRules(SchedulerChainGraph g) {
    java.util.Set<String> rules = new java.util.HashSet<String>();
    for (SchedulerChainGraph.Edge e : g.edges) {
      rules.add(e.rule);
    }
    return rules.size() + g.unparsed.size();
  }

  // ------------------------------------------------------------------ akcje

  private void retry(SchedulerChainGraph.Node n) {
    alter(n, "NOT_STARTED", msg("SchedChain-retry"), msg("SchedChain-confirm-retry", n.name, run.jobName));
  }

  private void skip(SchedulerChainGraph.Node n) {
    alter(n, "SUCCEEDED", msg("SchedChain-skip"), msg("SchedChain-confirm-skip", n.name, run.jobName));
  }

  private void alter(SchedulerChainGraph.Node n, String state, String title, String question) {
    if (run == null || !run.isRunning()) {
      return;
    }
    if (SchedulerChainData.viaJob(run, user)) {
      question += "\n\n" + msg("SchedChain-via-job", run.jobOwner);
    }
    String sql = SchedulerChainData.alterSql(run, n.name, state, user);
    if (!confirmSql(title, question, sql)) {
      return;
    }
    try {
      SchedulerChainData.execute(database.getConnection(), sql);
      reloadSoon();
    } catch (Exception ex) {
      MessageBox.show(this, title, ex.getMessage(), ModalResult.OK, MessageBox.ERROR);
    }
  }

  private void runFrom(SchedulerChainGraph.Node n) {
    String title = msg("SchedChain-run-from");
    List<SchedulerChainGraph.Node> done = graph.doneBefore(n);
    String question;
    if (done.isEmpty()) {
      question = msg("SchedChain-confirm-run-from-all", chain, n.name);
    } else {
      StringBuilder sb = new StringBuilder();
      for (SchedulerChainGraph.Node d : done) {
        sb.append(sb.length() > 0 ? ", " : "").append(d.name);
      }
      question = msg("SchedChain-confirm-run-from", chain, n.name, sb.toString());
    }
    if (run != null && run.isRunning()) {
      question += "\n\n" + msg("SchedChain-still-running", run.jobName);
    }
    if (!confirmSql(title, question, SchedulerChainData.runFromSql(graph, owner, chain, n))) {
      return;
    }
    try {
      String job = SchedulerChainData.runFrom(database.getConnection(), graph, owner, chain, n);
      runKey = owner + "." + job + "#";
      status.setText(msg("SchedChain-started", job));
      Timer t = new Timer(1000, new ActionListener() {
        public void actionPerformed(ActionEvent e) {
          reload();
        }
      });
      t.setRepeats(false);
      t.start();
    } catch (Exception ex) {
      MessageBox.show(this, title, ex.getMessage(), ModalResult.OK, MessageBox.ERROR);
    }
  }

  private void stopRun() {
    if (run == null || !run.isRunning()) {
      return;
    }
    String title = msg("SchedChain-stop");
    String sql = SchedulerChainData.stopSql(run);
    if (!confirmSql(title, msg("SchedChain-confirm-stop", run.jobName), sql)) {
      return;
    }
    try {
      SchedulerChainData.execute(database.getConnection(), sql);
      reloadSoon();
    } catch (Exception ex) {
      MessageBox.show(this, title, ex.getMessage(), ModalResult.OK, MessageBox.ERROR);
    }
  }

  /**
   * Okno akcji: pytanie i blok PL/SQL, ktory zostanie wykonany (do skopiowania, np. do uruchomienia na innej bazie
   * albo do skryptu). @return true - Wykonaj
   */
  boolean confirmSql(String title, String question, String sql) {
    final javax.swing.JDialog dialog = new javax.swing.JDialog(SwingUtilities.getWindowAncestor(this), title,
      java.awt.Dialog.ModalityType.APPLICATION_MODAL);
    final boolean[] result = {false};
    JPanel content = new JPanel(new BorderLayout(0, 8));
    content.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
    content.add(new JLabel("<html>" + esc(question).replace("\n", "<br>") + "</html>"), BorderLayout.NORTH);
    final javax.swing.JTextArea text = new javax.swing.JTextArea(sql);
    text.setEditable(false);
    text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
    text.setCaretPosition(0);
    JScrollPane scroll = new JScrollPane(text);
    scroll.setPreferredSize(new Dimension(860, Math.min(420, 60 + 16 * sql.split("\n").length)));
    content.add(scroll, BorderLayout.CENTER);
    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
    JButton execute = new JButton(msg("SchedChain-execute"));
    execute.addActionListener(e -> {
      result[0] = true;
      dialog.dispose();
    });
    JButton copy = new JButton(msg("SchedChain-copy-sql"));
    copy.addActionListener(e -> java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
      .setContents(new java.awt.datatransfer.StringSelection(text.getText()), null));
    JButton cancel = new JButton(msg("SchedChain-cancel"));
    cancel.addActionListener(e -> dialog.dispose());
    buttons.add(execute);
    buttons.add(copy);
    buttons.add(cancel);
    content.add(buttons, BorderLayout.SOUTH);
    dialog.setContentPane(content);
    dialog.getRootPane().setDefaultButton(cancel);
    dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
      javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
    dialog.pack();
    dialog.setLocationRelativeTo(this);
    dialog.setVisible(true);
    return result[0];
  }

  private void details(SchedulerChainGraph.Node n) {
    MessageBox.show(this, n.name, nodeText(n, false), ModalResult.OK);
  }

  /** Opis kroku (podpowiedz w HTML albo tekst okna szczegolow) */
  String nodeText(SchedulerChainGraph.Node n, boolean html) {
    List<String> lines = new ArrayList<String>();
    if (!"PROGRAM".equals(n.stepType)) {
      lines.add(n.stepType);
    }
    if (n.program != null) {
      lines.add(msg("SchedChain-program") + ": " + n.program);
    }
    if (n.skip) {
      lines.add(msg("SchedChain-skip-flag"));
    }
    if (n.pause) {
      lines.add(msg("SchedChain-pause-flag"));
    }
    if (n.state != null) {
      lines.add(msg("SchedChain-state") + ": " + n.state);
    }
    if (n.startDate != null) {
      lines.add(msg("SchedChain-start") + ": " + n.startDate + (n.duration != null ? "  (" + n.duration + ")" : ""));
    }
    if (n.info != null) {
      lines.add(msg("SchedChain-error") + ": " + n.info);
    }
    for (SchedulerChainGraph.Edge e : graph.edges) {
      if (e.to == n) {
        lines.add("<- " + SchedulerChainGraph.edgeText(e));
      }
    }
    if (!html) {
      return String.join("\n", lines);
    }
    StringBuilder sb = new StringBuilder("<html><b>").append(esc(n.name)).append("</b>");
    for (String l : lines) {
      sb.append("<br>").append(esc(l).replace("\n", "<br>"));
    }
    return sb.toString();
  }

  private static String esc(String s) {
    return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }

  private static boolean eq(String a, String b) {
    return a == null ? b == null : a.equals(b);
  }

  // ------------------------------------------------------------------ rysowanie

  /** Kolory (jasne / ciemne) */
  static class Colors {
    Color background;
    Color text;
    Color subText;
    Color terminal;
    Color terminalBorder;
    Color neutral;
    Color neutralBorder;

    static Colors of(boolean dark) {
      Colors k = new Colors();
      k.background = dark ? new Color(40, 42, 46) : Color.WHITE;
      k.text = dark ? new Color(225, 225, 225) : new Color(30, 30, 30);
      k.subText = dark ? new Color(160, 165, 175) : new Color(100, 100, 110);
      k.terminal = dark ? new Color(70, 72, 78) : new Color(232, 232, 236);
      k.terminalBorder = dark ? new Color(140, 140, 150) : new Color(120, 120, 130);
      k.neutral = dark ? new Color(48, 52, 60) : new Color(246, 248, 252);
      k.neutralBorder = dark ? new Color(110, 130, 170) : new Color(90, 110, 150);
      return k;
    }
  }

  /** Wypelnienie i obramowanie kroku wg stanu: {fill, border} */
  static Color[] stateColors(String state, boolean dark, Colors k) {
    if (state == null || state.equals("NOT_STARTED")) {
      return new Color[] {k.neutral, k.neutralBorder};
    }
    if (state.equals("SUCCEEDED")) {
      return dark ? new Color[] {new Color(35, 70, 40), new Color(90, 170, 90)}
        : new Color[] {new Color(222, 242, 222), new Color(60, 140, 60)};
    }
    if (state.equals("FAILED")) {
      return dark ? new Color[] {new Color(95, 35, 35), new Color(225, 95, 95)}
        : new Color[] {new Color(252, 218, 218), new Color(190, 40, 40)};
    }
    if (state.equals("RUNNING") || state.equals("SCHEDULED") || state.startsWith("RETRY")) {
      return dark ? new Color[] {new Color(30, 55, 95), new Color(100, 150, 230)}
        : new Color[] {new Color(218, 232, 252), new Color(40, 100, 190)};
    }
    if (state.equals("PAUSED") || state.equals("STALLED")) {
      return dark ? new Color[] {new Color(90, 70, 30), new Color(230, 170, 60)}
        : new Color[] {new Color(252, 238, 205), new Color(200, 130, 20)};
    }
    return dark ? new Color[] {new Color(62, 62, 62), new Color(150, 150, 150)}
      : new Color[] {new Color(228, 228, 228), new Color(120, 120, 120)};
  }

  static Color edgeColor(SchedulerChainGraph.Kind kind, boolean dark) {
    switch (kind) {
      case OK:
        return dark ? new Color(110, 190, 110) : new Color(50, 140, 50);
      case FAIL:
      case STOP:
        return dark ? new Color(235, 110, 110) : new Color(200, 50, 50);
      case OTHER:
        return dark ? new Color(120, 150, 220) : new Color(80, 100, 170);
      default:
        return dark ? new Color(150, 150, 155) : new Color(125, 125, 130);
    }
  }

  /** Plotno diagramu */
  class Canvas extends JComponent {

    private static final long serialVersionUID = 1L;

    private final List<Shape> edgeShapes = new ArrayList<Shape>();

    Canvas() {
      setToolTipText("");
      setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
      MouseAdapter mouse = new MouseAdapter() {
        @Override
        public void mousePressed(MouseEvent e) {
          popup(e);
        }

        @Override
        public void mouseReleased(MouseEvent e) {
          popup(e);
        }

        @Override
        public void mouseClicked(MouseEvent e) {
          if (graph != null && e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
            SchedulerChainGraph.Node n = graph.nodeAt(e.getX(), e.getY());
            if (n != null && !n.isTerminal()) {
              details(n);
            }
          }
        }
      };
      addMouseListener(mouse);
    }

    private void popup(MouseEvent e) {
      if (!e.isPopupTrigger() || graph == null) {
        return;
      }
      final SchedulerChainGraph.Node n = graph.nodeAt(e.getX(), e.getY());
      if (n == null || n.isTerminal()) {
        return;
      }
      JPopupMenu menu = new JPopupMenu();
      boolean live = run != null && run.isRunning();
      String st = n.state == null ? "" : n.state;
      boolean busy = st.equals("RUNNING") || st.equals("SCHEDULED") || st.startsWith("RETRY");
      JMenuItem retry = new JMenuItem(msg("SchedChain-retry"));
      retry.setEnabled(live && !busy);
      retry.addActionListener(a -> retry(n));
      menu.add(retry);
      JMenuItem skip = new JMenuItem(msg("SchedChain-skip"));
      skip.setEnabled(live && !busy && !st.equals("SUCCEEDED"));
      skip.addActionListener(a -> skip(n));
      menu.add(skip);
      menu.addSeparator();
      JMenuItem from = new JMenuItem(msg("SchedChain-run-from"));
      from.addActionListener(a -> runFrom(n));
      menu.add(from);
      menu.addSeparator();
      JMenuItem det = new JMenuItem(msg("SchedChain-details"));
      det.addActionListener(a -> details(n));
      menu.add(det);
      menu.show(this, e.getX(), e.getY());
    }

    FontMetrics metrics(boolean bold) {
      return getFontMetrics(bold ? getFont().deriveFont(Font.BOLD) : getFont());
    }

    void layoutGraph() {
      if (graph != null) {
        graph.measure(new SchedulerChainGraph.Measure() {
          public int width(String text, boolean bold) {
            return metrics(bold).stringWidth(text);
          }

          public int lineHeight() {
            return metrics(false).getHeight();
          }
        });
        graph.layout();
      }
      revalidate();
      repaint();
    }

    @Override
    public Dimension getPreferredSize() {
      if (graph == null) {
        return new Dimension(100, 100);
      }
      int[] s = graph.size();
      return new Dimension(s[0], s[1]);
    }

    @Override
    public String getToolTipText(MouseEvent e) {
      if (graph == null) {
        return null;
      }
      SchedulerChainGraph.Node n = graph.nodeAt(e.getX(), e.getY());
      if (n != null) {
        return n.isTerminal() ? null : nodeText(n, true);
      }
      BasicStroke hit = new BasicStroke(7);
      for (int i = 0; i < edgeShapes.size() && i < graph.edges.size(); i++) {
        if (hit.createStrokedShape(edgeShapes.get(i)).contains(e.getX(), e.getY())) {
          return "<html>" + esc(SchedulerChainGraph.edgeText(graph.edges.get(i))) + "</html>";
        }
      }
      return null;
    }

    @Override
    public Point getToolTipLocation(MouseEvent e) {
      return new Point(e.getX() + 14, e.getY() + 16);
    }

    @Override
    protected void paintComponent(Graphics g0) {
      boolean dark = DarkTheme.isDark();
      Colors k = Colors.of(dark);
      Graphics2D g = (Graphics2D) g0.create();
      g.setColor(k.background);
      g.fillRect(0, 0, getWidth(), getHeight());
      if (graph == null) {
        g.dispose();
        return;
      }
      g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
      paintGraph(g, graph, k, dark, edgeShapes, getFont());
      g.dispose();
    }
  }

  /** Rysunek grafu (okno i obraz w testach) */
  static void paintGraph(Graphics2D g, SchedulerChainGraph graph, Colors k, boolean dark, List<Shape> edgeShapes, Font font) {
    edgeShapes.clear();
    Font bold = font.deriveFont(Font.BOLD);
    FontMetrics fm = g.getFontMetrics(font);
    int backIndex = 0;
    int base = graph.bottom();
    Stroke solid = new BasicStroke(1.4f);
    Stroke dashed = new BasicStroke(1.4f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {5f, 4f}, 0f);
    for (SchedulerChainGraph.Edge e : graph.edges) {
      Path2D p = new Path2D.Double();
      double ex;
      double ey;
      double cx;
      double cy;
      SchedulerChainGraph.Node a = e.from;
      SchedulerChainGraph.Node b = e.to;
      if (a == b) {
        // petla nad krokiem (np. ponowienie kroku po bledzie)
        double x1 = a.x + a.width - 18;
        double x2 = a.x + 18;
        p.moveTo(x1, a.y);
        p.curveTo(x1, a.y - 34, x2, a.y - 34, x2, a.y);
        cx = x2;
        cy = a.y - 34;
        ex = x2;
        ey = a.y;
      } else if (e.back) {
        // luk pod wezlami
        double y = base + 22 + 12 * backIndex++;
        double x1 = a.x + a.width / 2.0;
        double x2 = b.x + b.width / 2.0;
        p.moveTo(x1, a.y + a.height);
        p.curveTo(x1, y, x2, y, x2, b.y + b.height);
        cx = x2;
        cy = y;
        ex = x2;
        ey = b.y + b.height;
      } else {
        double x1 = a.x + a.width;
        double y1 = a.cy();
        double x2 = b.x;
        double y2 = b.cy();
        p.moveTo(x1, y1);
        if (e.via != null) {
          // objazd nad albo pod wezlami warstw posrednich
          double y = e.via[0] + e.bend;
          double xa = Math.max(x1 + 10, e.via[1]);
          double xb = Math.min(x2 - 10, e.via[2]);
          double d1 = (xa - x1) / 2;
          double d2 = (x2 - xb) / 2;
          p.curveTo(x1 + d1, y1, xa - d1, y, xa, y);
          p.lineTo(xb, y);
          p.curveTo(xb + d2, y, x2 - d2, y2, x2, y2);
          cx = x2 - d2;
        } else {
          double d = Math.max(30, (x2 - x1) / 2);
          p.curveTo(x1 + d, y1 + e.bend, x2 - d, y2 + e.bend, x2, y2);
          cx = x2 - d;
        }
        cy = y2;
        ex = x2;
        ey = y2;
      }
      edgeShapes.add(p);
      Color c = edgeColor(e.kind, dark);
      g.setColor(c);
      g.setStroke(e.kind == SchedulerChainGraph.Kind.OTHER || e.kind == SchedulerChainGraph.Kind.STOP ? dashed : solid);
      g.draw(p);
      g.setStroke(solid);
      arrow(g, cx, cy, ex, ey);
      if (e.label != null) {
        g.setFont(font);
        g.setColor(k.subText);
        g.drawString(e.label, (int) (ex - fm.stringWidth(e.label) - 6), (int) ey - 5);
      }
    }
    int lh = fm.getHeight();
    for (SchedulerChainGraph.Node n : graph.nodes.values()) {
      if (n.isTerminal()) {
        RoundRectangle2D r = new RoundRectangle2D.Double(n.x, n.y, n.width, n.height, n.height, n.height);
        g.setColor(k.terminal);
        g.fill(r);
        g.setColor(k.terminalBorder);
        g.setStroke(solid);
        g.draw(r);
        g.setFont(bold);
        g.setColor(k.text);
        int w = g.getFontMetrics().stringWidth(n.name);
        g.drawString(n.name, n.x + (n.width - w) / 2, n.y + SchedulerChainGraph.PAD + fm.getAscent());
        continue;
      }
      Color[] sc = stateColors(n.state, dark, k);
      RoundRectangle2D r = new RoundRectangle2D.Double(n.x, n.y, n.width, n.height, 10, 10);
      g.setColor(sc[0]);
      g.fill(r);
      g.setColor(sc[1]);
      g.setStroke(new BasicStroke("RUNNING".equals(n.state) || "FAILED".equals(n.state) ? 2.4f : 1.4f));
      g.draw(r);
      int y = n.y + SchedulerChainGraph.PAD + fm.getAscent();
      g.setFont(bold);
      g.setColor(k.text);
      g.drawString(n.name, n.x + SchedulerChainGraph.PAD, y);
      g.setFont(font);
      for (int i = 0; i < n.lines.size(); i++) {
        y += lh;
        boolean stateLine = n.state != null && i == n.lines.size() - 1;
        g.setColor(stateLine ? sc[1] : k.subText);
        g.drawString(n.lines.get(i), n.x + SchedulerChainGraph.PAD, y);
      }
      if (n.skip || n.pause) {
        g.setColor(k.subText);
        String f = n.skip ? "SKIP" : "PAUSE";
        g.drawString(f, n.x + n.width - SchedulerChainGraph.PAD - fm.stringWidth(f), n.y + SchedulerChainGraph.PAD + fm.getAscent());
      }
    }
  }

  private static void arrow(Graphics2D g, double fx, double fy, double x, double y) {
    double ang = Math.atan2(y - fy, x - fx);
    double len = 9;
    Path2D a = new Path2D.Double();
    a.moveTo(x, y);
    a.lineTo(x - len * Math.cos(ang - 0.4), y - len * Math.sin(ang - 0.4));
    a.lineTo(x - len * Math.cos(ang + 0.4), y - len * Math.sin(ang + 0.4));
    a.closePath();
    g.fill(a);
  }

}

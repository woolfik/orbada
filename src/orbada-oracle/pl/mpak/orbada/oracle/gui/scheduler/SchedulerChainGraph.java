package pl.mpak.orbada.oracle.gui.scheduler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ORBADA (1.3.12): graf chaina Oracle Scheduler do podgladu - kroki jako wezly, reguly jako krawedzie
 * (od krokow z warunku reguly do krokow z akcji START, do END albo do kroku z akcji STOP), uklad warstwami
 * od lewej (START) do prawej (END). Stan krokow z wybranego uruchomienia. Same dane, bez Swinga.
 */
class SchedulerChainGraph {

  final static String START = "START";
  final static String END = "END";
  /** prefiks kluczy wezlow START i END (nie koliduje z nazwami krokow) */
  private final static String TERMINAL = "#";

  /** Rodzaj krawedzi wg warunku reguly (kolor linii) */
  enum Kind {
    /** krok SUCCEEDED */
    OK,
    /** krok FAILED / ERROR_CODE */
    FAIL,
    /** krok COMPLETED / STOPPED (dowolne zakonczenie) */
    ANY,
    /** warunek bez krokow (TRUE) - od wezla START */
    START,
    /** akcja STOP */
    STOP,
    /** inny warunek (NOT, porownania, zdarzenia) */
    OTHER
  }

  static class Node {
    final String name;
    /** null dla START i END */
    String stepType;
    String program;
    /** stan z wybranego uruchomienia (null - tylko definicja) */
    String state;
    String errorCode;
    String info;
    String startDate;
    String duration;
    boolean skip;
    boolean pause;
    int layer;
    double order;
    int x;
    int y;
    int width;
    int height;
    List<String> lines = new ArrayList<String>();

    Node(String name) {
      this.name = name;
    }

    boolean isTerminal() {
      return stepType == null;
    }

    boolean contains(int px, int py) {
      return px >= x && px <= x + width && py >= y && py <= y + height;
    }

    int cy() {
      return y + height / 2;
    }
  }

  static class Edge {
    final Node from;
    final Node to;
    final Kind kind;
    final String rule;
    final String condition;
    final String action;
    /** krawedz wsteczna (cykl, np. ponowienie kroku po bledzie) - rysowana lukiem pod wezlami */
    boolean back;
    /** tekst przy krawedzi do END (np. kod zakonczenia) */
    String label;
    /**
     * Objazd krawedzi przeskakujacej warstwy nad albo pod wezlami posrednimi: {y, x poczatku, x konca}
     * odcinka poziomego; null - zwykla krzywa
     */
    int[] via;
    /** przesuniecie krzywej, gdy kilka regul laczy te same kroki */
    int bend;

    Edge(Node from, Node to, Kind kind, String rule, String condition, String action) {
      this.from = from;
      this.to = to;
      this.kind = kind;
      this.rule = rule;
      this.condition = condition;
      this.action = action;
    }
  }

  /** Pomiar tekstu (FontMetrics w oknie, stala szerokosc w testach) */
  interface Measure {
    int width(String text, boolean bold);

    int lineHeight();
  }

  final static int GAP_X = 70;
  final static int GAP_Y = 24;
  final static int MARGIN = 24;
  final static int PAD = 8;

  final Map<String, Node> nodes = new LinkedHashMap<String, Node>();
  final List<Edge> edges = new ArrayList<Edge>();
  /** Reguly, ktorych akcji nie udalo sie rozpoznac (pokazywane na pasku stanu) */
  final List<String> unparsed = new ArrayList<String>();

  // ------------------------------------------------------------------ budowa

  void addStep(String name, String stepType, String program, boolean skip, boolean pause) {
    Node n = new Node(name);
    n.stepType = stepType == null ? "PROGRAM" : stepType;
    n.program = program;
    n.skip = skip;
    n.pause = pause;
    nodes.put(name.toUpperCase(Locale.ROOT), n);
  }

  Node step(String name) {
    if (name == null) {
      return null;
    }
    Node n = nodes.get(unquote(name).toUpperCase(Locale.ROOT));
    return n == null || n.isTerminal() ? null : n;
  }

  private Node terminal(String name) {
    Node n = nodes.get(TERMINAL + name);
    if (n == null) {
      n = new Node(name);
      nodes.put(TERMINAL + name, n);
    }
    return n;
  }

  Node startNode() {
    return nodes.get(TERMINAL + START);
  }

  Node endNode() {
    return nodes.get(TERMINAL + END);
  }

  private final static Pattern ACTION = Pattern.compile("^\\s*(START|STOP|END)\\b\\s*(.*)$",
    Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
  private final static Pattern TOKEN = Pattern.compile("\"[^\"]+\"|[A-Za-z_][A-Za-z0-9_$#]*");
  private final static Pattern LOGIC = Pattern.compile("\\b(AND|OR)\\b");

  /** Dodaje regule: krawedzie od krokow z warunku (albo od START) do celu akcji */
  void addRule(String rule, String condition, String action) {
    Matcher m = ACTION.matcher(action == null ? "" : action);
    if (!m.matches()) {
      unparsed.add(rule + ": " + action);
      return;
    }
    String verb = m.group(1).toUpperCase(Locale.ROOT);
    String rest = m.group(2).trim();
    Map<Node, Kind> sources = sources(condition);
    if (sources.isEmpty()) {
      sources.put(terminal(START), Kind.START);
    }
    List<Node> targets = new ArrayList<Node>();
    String label = null;
    if (verb.equals("END")) {
      targets.add(terminal(END));
      label = rest.length() > 0 ? rest : null;
    } else {
      for (String t : rest.split(",")) {
        Node n = step(t.trim());
        if (n != null) {
          targets.add(n);
        }
      }
      if (targets.isEmpty()) {
        unparsed.add(rule + ": " + action);
        return;
      }
    }
    for (Map.Entry<Node, Kind> s : sources.entrySet()) {
      for (Node t : targets) {
        Edge e = new Edge(s.getKey(), t, verb.equals("STOP") ? Kind.STOP : s.getValue(), rule, condition, action);
        e.label = label;
        edges.add(e);
      }
    }
  }

  /** Kroki z warunku reguly i rodzaj warunku dla kazdego z nich */
  Map<Node, Kind> sources(String condition) {
    Map<Node, Kind> result = new LinkedHashMap<Node, Kind>();
    if (condition == null) {
      return result;
    }
    List<int[]> found = new ArrayList<int[]>();
    List<Node> steps = new ArrayList<Node>();
    Matcher m = TOKEN.matcher(condition);
    while (m.find()) {
      Node n = step(m.group());
      // nazwa kroku poprzedzona kropka to atrybut (np. :A.state), nie krok
      if (n != null && !(m.start() > 0 && condition.charAt(m.start() - 1) == '.')) {
        found.add(new int[] {m.start(), m.end()});
        steps.add(n);
      }
    }
    for (int i = 0; i < steps.size(); i++) {
      int from = found.get(i)[1];
      int to = i + 1 < steps.size() ? found.get(i + 1)[0] : condition.length();
      // tekst od poprzedniego kroku (albo poczatku) - negacja "NOT :KROK" z dowolnymi odstepami
      int prev = i > 0 ? found.get(i - 1)[1] : 0;
      String before = condition.substring(prev, found.get(i)[0]).toUpperCase(Locale.ROOT);
      String seg = cutAtLogic(condition.substring(from, to).toUpperCase(Locale.ROOT));
      Kind k;
      if (seg.matches("(?s)\\s*NOT\\b.*") || before.matches("(?s).*\\bNOT\\s*:?\\s*$") || seg.contains("!=")
        || seg.contains("<>")) {
        k = Kind.OTHER;
      } else if (seg.contains("SUCCEEDED")) {
        k = Kind.OK;
      } else if (seg.contains("FAILED") || seg.contains("ERROR_CODE")) {
        k = Kind.FAIL;
      } else if (seg.contains("COMPLETED") || seg.contains("STOPPED")) {
        k = Kind.ANY;
      } else {
        k = Kind.OTHER;
      }
      Kind old = result.get(steps.get(i));
      result.put(steps.get(i), old == null || old == k ? k : Kind.OTHER);
    }
    return result;
  }

  private static String cutAtLogic(String seg) {
    Matcher m = LOGIC.matcher(seg);
    return m.find() ? seg.substring(0, m.start()) : seg;
  }

  static String unquote(String s) {
    s = s.trim();
    if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
      return s.substring(1, s.length() - 1).replace("\"\"", "\"");
    }
    return s;
  }

  // ------------------------------------------------------------------ stan uruchomienia

  void clearState() {
    for (Node n : nodes.values()) {
      n.state = null;
      n.errorCode = null;
      n.info = null;
      n.startDate = null;
      n.duration = null;
    }
  }

  List<Node> steps() {
    List<Node> list = new ArrayList<Node>();
    for (Node n : nodes.values()) {
      if (!n.isTerminal()) {
        list.add(n);
      }
    }
    return list;
  }

  /**
   * Kroki uruchamiane (posrednio) po kroku: osiagalne krawedziami START z danego kroku (sam krok tez).
   * Pozostale kroki przy "uruchom od kroku" sa oznaczane jako wykonane.
   */
  Set<Node> downstream(Node from) {
    Set<Node> seen = new LinkedHashSet<Node>();
    List<Node> todo = new ArrayList<Node>();
    todo.add(from);
    while (!todo.isEmpty()) {
      Node n = todo.remove(todo.size() - 1);
      if (n.isTerminal() || !seen.add(n)) {
        continue;
      }
      for (Edge e : edges) {
        if (e.from == n && e.kind != Kind.STOP) {
          todo.add(e.to);
        }
      }
    }
    return seen;
  }

  /** Kroki oznaczane jako wykonane przy uruchomieniu chaina od kroku */
  List<Node> doneBefore(Node from) {
    Set<Node> down = downstream(from);
    List<Node> list = new ArrayList<Node>();
    for (Node n : steps()) {
      if (!down.contains(n)) {
        list.add(n);
      }
    }
    return list;
  }

  // ------------------------------------------------------------------ uklad

  /** Rozmiary wezlow wg tekstu */
  void measure(Measure m) {
    int lh = m.lineHeight();
    for (Node n : nodes.values()) {
      n.lines.clear();
      if (n.isTerminal()) {
        n.width = Math.max(56, m.width(n.name, true) + 2 * PAD + 8);
        n.height = lh + 2 * PAD;
        continue;
      }
      if (n.program != null) {
        n.lines.add(n.program);
      } else if (!"PROGRAM".equals(n.stepType)) {
        n.lines.add(n.stepType);
      }
      if (n.state != null) {
        n.lines.add(n.state + (n.errorCode != null && !"0".equals(n.errorCode) ? " (" + n.errorCode + ")" : ""));
      }
      int w = m.width(n.name, true) + (n.skip || n.pause ? m.width(" PAUSE", false) : 0);
      for (String s : n.lines) {
        w = Math.max(w, m.width(s, false));
      }
      n.width = Math.max(90, w + 2 * PAD);
      n.height = (1 + n.lines.size()) * lh + 2 * PAD;
    }
  }

  /** Warstwy wg najdluzszej sciezki od START (cykle przerwane), kolejnosc barycentryczna, wspolrzedne */
  void layout() {
    List<Node> all = new ArrayList<Node>(nodes.values());
    // krawedzie wsteczne: DFS od START, potem od pozostalych wezlow
    for (Edge e : edges) {
      e.back = false;
    }
    Set<Node> done = new HashSet<Node>();
    Set<Node> stack = new HashSet<Node>();
    if (startNode() != null) {
      dfs(startNode(), done, stack);
    }
    for (Node n : all) {
      if (!done.contains(n) && n != endNode()) {
        dfs(n, done, stack);
      }
    }
    if (endNode() != null) {
      dfs(endNode(), done, stack);
    }
    // najdluzsza sciezka po krawedziach "do przodu"
    for (Node n : all) {
      n.layer = n == startNode() ? 0 : 1;
    }
    boolean changed = true;
    for (int guard = 0; changed && guard < all.size() + 2; guard++) {
      changed = false;
      for (Edge e : edges) {
        if (!e.back && e.from != e.to && e.to.layer < e.from.layer + 1) {
          e.to.layer = e.from.layer + 1;
          changed = true;
        }
      }
    }
    int max = 0;
    for (Node n : all) {
      if (n != endNode()) {
        max = Math.max(max, n.layer);
      }
    }
    if (endNode() != null) {
      endNode().layer = max + 1;
      max++;
    }
    List<List<Node>> layers = new ArrayList<List<Node>>();
    for (int i = 0; i <= max; i++) {
      layers.add(new ArrayList<Node>());
    }
    for (Node n : all) {
      layers.get(n.layer).add(n);
    }
    for (List<Node> layer : layers) {
      for (int i = 0; i < layer.size(); i++) {
        layer.get(i).order = i;
      }
    }
    for (int pass = 0; pass < 6; pass++) {
      for (int i = 1; i < layers.size(); i++) {
        order(layers.get(i), true);
      }
      for (int i = layers.size() - 2; i >= 0; i--) {
        order(layers.get(i), false);
      }
    }
    int tallest = 0;
    for (List<Node> layer : layers) {
      tallest = Math.max(tallest, height(layer));
    }
    // miejsce na petle nad krokiem (regula uruchamiajaca ten sam krok)
    int top = MARGIN;
    for (Edge e : edges) {
      if (e.from == e.to) {
        top = MARGIN + 26;
      }
    }
    int x = MARGIN;
    for (List<Node> layer : layers) {
      if (layer.isEmpty()) {
        continue;
      }
      int w = 0;
      for (Node n : layer) {
        w = Math.max(w, n.width);
      }
      int y = top + (tallest - height(layer)) / 2;
      for (Node n : layer) {
        n.x = x + (w - n.width) / 2;
        n.y = y;
        y += n.height + GAP_Y;
      }
      x += w + GAP_X;
    }
    route();
  }

  /** Objazdy krawedzi przeskakujacych warstwy i rozsuniecie krawedzi rownoleglych */
  void route() {
    Set<Node> loops = new HashSet<Node>();
    for (Edge e : edges) {
      if (e.from == e.to) {
        loops.add(e.from);
      }
    }
    Map<String, Integer> pairs = new HashMap<String, Integer>();
    int above = 0;
    int below = 0;
    for (Edge e : edges) {
      e.via = null;
      String key = System.identityHashCode(e.from) + ">" + System.identityHashCode(e.to);
      Integer k = pairs.get(key);
      e.bend = k == null ? 0 : (k % 2 == 1 ? 1 : -1) * ((k + 1) / 2) * 12;
      pairs.put(key, k == null ? 1 : k + 1);
      if (e.back || e.from == e.to) {
        continue;
      }
      int y1 = e.from.cy();
      int y2 = e.to.cy();
      int top = Integer.MAX_VALUE;
      int bottom = Integer.MIN_VALUE;
      int left = Integer.MAX_VALUE;
      int right = Integer.MIN_VALUE;
      boolean hit = false;
      for (Node n : nodes.values()) {
        // tylko wezly warstw miedzy koncami krawedzi
        if (n.layer <= e.from.layer || n.layer >= e.to.layer) {
          continue;
        }
        // nad krokiem z petla objazd idzie ponad petla
        top = Math.min(top, n.y - (loops.contains(n) ? 28 : 0));
        bottom = Math.max(bottom, n.y + n.height);
        left = Math.min(left, n.x);
        right = Math.max(right, n.x + n.width);
        if (n.y - 6 < Math.max(y1, y2) && n.y + n.height + 6 > Math.min(y1, y2)) {
          hit = true;
        }
      }
      if (!hit) {
        continue;
      }
      int mid = (y1 + y2) / 2;
      // gora tylko gdy objazd zmiesci sie nad rysunkiem
      boolean up = top - 14 - 10 * above >= 6 && Math.abs(top - mid) <= Math.abs(bottom - mid);
      int y = up ? top - 14 - 10 * above++ : bottom + 14 + 10 * below++;
      e.via = new int[] {y, left - 10, right + 10};
    }
  }

  private void dfs(Node n, Set<Node> done, Set<Node> stack) {
    if (done.contains(n)) {
      return;
    }
    done.add(n);
    stack.add(n);
    for (Edge e : edges) {
      if (e.from == n) {
        if (stack.contains(e.to)) {
          e.back = true;
        } else {
          dfs(e.to, done, stack);
        }
      }
    }
    stack.remove(n);
  }

  private static int height(List<Node> layer) {
    int h = 0;
    for (Node n : layer) {
      h += n.height + GAP_Y;
    }
    return Math.max(0, h - GAP_Y);
  }

  private void order(List<Node> layer, boolean byPredecessors) {
    for (Node n : layer) {
      double sum = 0;
      int count = 0;
      for (Edge e : edges) {
        if (e.back) {
          continue;
        }
        if (byPredecessors && e.to == n && e.from != n) {
          sum += e.from.order;
          count++;
        } else if (!byPredecessors && e.from == n && e.to != n) {
          sum += e.to.order;
          count++;
        }
      }
      if (count > 0) {
        n.order = sum / count * 0.85 + n.order * 0.15;
      }
    }
    Collections.sort(layer, new Comparator<Node>() {
      public int compare(Node a, Node b) {
        return Double.compare(a.order, b.order);
      }
    });
    for (int i = 0; i < layer.size(); i++) {
      layer.get(i).order = i;
    }
  }

  /** Rozmiar rysunku (z lukami krawedzi wstecznych pod wezlami) */
  int[] size() {
    int w = 0;
    for (Node n : nodes.values()) {
      w = Math.max(w, n.x + n.width);
    }
    int back = 0;
    for (Edge e : edges) {
      if (e.back && e.from != e.to) {
        back++;
      }
    }
    return new int[] {w + MARGIN, bottom() + MARGIN + (back > 0 ? 22 + 12 * back : 0)};
  }

  Node nodeAt(int x, int y) {
    for (Node n : nodes.values()) {
      if (n.contains(x, y)) {
        return n;
      }
    }
    return null;
  }

  /** Najnizszy punkt wezlow i objazdow (luki krawedzi wstecznych sa pod nim) */
  int bottom() {
    int h = 0;
    for (Node n : nodes.values()) {
      h = Math.max(h, n.y + n.height);
    }
    for (Edge e : edges) {
      if (e.via != null) {
        h = Math.max(h, e.via[0] + 4);
      }
    }
    return h;
  }

  /** Opis krawedzi do podpowiedzi */
  static String edgeText(Edge e) {
    return (e.rule != null ? e.rule + ": " : "") + oneLine(e.condition) + "  ->  " + oneLine(e.action);
  }

  static String oneLine(String s) {
    return s == null ? "" : s.replaceAll("\\s+", " ").trim();
  }

  /** Liczba krokow w kazdym stanie (pasek stanu) */
  Map<String, Integer> stateCounts() {
    Map<String, Integer> m = new HashMap<String, Integer>();
    for (Node n : steps()) {
      if (n.state != null) {
        Integer v = m.get(n.state);
        m.put(n.state, v == null ? 1 : v + 1);
      }
    }
    return m;
  }

}

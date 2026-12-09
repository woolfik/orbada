package pl.mpak.orbada.datamove.schema;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import pl.mpak.orbada.datamove.schema.SchemaModel.Column;
import pl.mpak.orbada.datamove.schema.SchemaModel.Constraint;
import pl.mpak.orbada.datamove.schema.SchemaModel.Schema;
import pl.mpak.orbada.datamove.schema.SchemaModel.Table;

/**
 * ORBADA (I3): diagram ER schematu - prostokaty tabel z kolumnami (PK, FK), linie kluczy obcych z "kurza lapka"
 * po stronie tabeli podrzednej, automatyczny uklad warstwowy (tabele nadrzedne po lewej, podrzedne po prawej,
 * kolejnosc w kolumnie wg srodkow ciezkosci sasiadow), tabele bez powiazan pod spodem. Tabele spoza diagramu
 * (inny schemat, poza maska), na ktore wskazuja klucze, rysowane jako szare prostokaty z sama nazwa.
 * Bez Swinga - wymiary tekstu z Measure; geometria wspolna dla rysowania w oknie i zapisu SVG.
 */
public class ErDiagram {

  /** Wymiary tekstu (Swing: FontMetrics; testy: stala szerokosc znaku) */
  public interface Measure {
    int width(String text, boolean bold);

    int lineHeight();
  }

  /** Wiersz w prostokacie tabeli */
  public static class Row {
    public final String name;
    public final String type;
    public final boolean pk;
    public final boolean fk;
    public final boolean notNull;

    Row(String name, String type, boolean pk, boolean fk, boolean notNull) {
      this.name = name;
      this.type = type == null ? "" : type;
      this.pk = pk;
      this.fk = fk;
      this.notNull = notNull;
    }

    public String marker() {
      return pk && fk ? "PF" : pk ? "PK" : fk ? "FK" : "";
    }
  }

  /** Prostokat tabeli */
  public static class Box {
    public final String name;
    public final String comment;
    /** tabela spoza diagramu (inny schemat albo poza maska) */
    public final boolean external;
    public final List<Row> rows = new ArrayList<Row>();
    /** liczba kolumn tabeli pominietych (tryb "tylko klucze") */
    public int hidden;
    public int x;
    public int y;
    public int width;
    public int height;
    int layer;
    double order;

    Box(String name, String comment, boolean external) {
      this.name = name;
      this.comment = comment;
      this.external = external;
    }

    public int centerX() {
      return x + width / 2;
    }

    public int centerY() {
      return y + height / 2;
    }

    public boolean contains(int px, int py) {
      return px >= x && px < x + width && py >= y && py < y + height;
    }
  }

  /** Klucz obcy: od tabeli podrzednej (child) do nadrzednej (parent) */
  public static class Link {
    public final String name;
    public final Box child;
    public final Box parent;
    public final List<String> columns;
    public final List<String> refColumns;
    /** wszystkie kolumny klucza obcego NOT NULL - powiazanie obowiazkowe */
    public final boolean mandatory;
    /** lamana: punkty x0,y0,x1,y1,... (pierwszy przy child, ostatni przy parent) */
    public int[] path = new int[0];
    /** kierunek wyjscia z child: -1 w lewo, 1 w prawo; to samo dla parent */
    public int childSide;
    public int parentSide;

    Link(String name, Box child, Box parent, List<String> columns, List<String> refColumns, boolean mandatory) {
      this.name = name;
      this.child = child;
      this.parent = parent;
      this.columns = columns;
      this.refColumns = refColumns;
      this.mandatory = mandatory;
    }
  }

  public static final int PAD = 6;
  public static final int GAP_X = 90;
  public static final int GAP_Y = 28;
  public static final int MARGIN = 20;

  public final String title;
  public final List<Box> boxes = new ArrayList<Box>();
  public final List<Link> links = new ArrayList<Link>();
  private final Map<String, Box> byName = new HashMap<String, Box>();
  private int lineHeight = 16;

  private ErDiagram(String title) {
    this.title = title;
  }

  /**
   * Diagram tabel schematu.
   * @param allColumns false - tylko kolumny kluczy (PK, FK)
   */
  public static ErDiagram of(Schema s, boolean allColumns) {
    ErDiagram d = new ErDiagram(s.name);
    for (Table t : s.tables.values()) {
      Set<String> pk = new HashSet<String>();
      Set<String> fk = new HashSet<String>();
      for (Constraint c : t.constraints) {
        if (c.kind == SchemaModel.PRIMARY) {
          for (String col : c.columns) {
            pk.add(col.toUpperCase(Locale.ROOT));
          }
        } else if (c.kind == SchemaModel.FOREIGN) {
          for (String col : c.columns) {
            fk.add(col.toUpperCase(Locale.ROOT));
          }
        }
      }
      Box b = new Box(t.name, t.comment, false);
      for (Column c : t.columns.values()) {
        String key = c.name.toUpperCase(Locale.ROOT);
        boolean isPk = pk.contains(key);
        boolean isFk = fk.contains(key);
        if (allColumns || isPk || isFk) {
          b.rows.add(new Row(c.name, c.type, isPk, isFk, !c.nullable));
        } else {
          b.hidden++;
        }
      }
      d.add(b);
    }
    for (Table t : s.tables.values()) {
      for (Constraint c : t.constraints) {
        if (c.kind != SchemaModel.FOREIGN || c.refTable == null) {
          continue;
        }
        boolean other = c.refSchema != null && s.name != null && !c.refSchema.equalsIgnoreCase(s.name);
        String refName = other ? c.refSchema + "." + c.refTable : c.refTable;
        Box parent = d.byName.get(key(refName));
        if (parent == null) {
          parent = new Box(refName, null, true);
          d.add(parent);
        }
        boolean mandatory = true;
        for (String col : c.columns) {
          Column column = column(t, col);
          if (column == null || column.nullable) {
            mandatory = false;
          }
        }
        d.links.add(new Link(c.name, d.byName.get(key(t.name)), parent, new ArrayList<String>(c.columns),
          new ArrayList<String>(c.refColumns), mandatory));
      }
    }
    return d;
  }

  private static Column column(Table t, String name) {
    Column c = t.columns.get(name);
    if (c == null) {
      for (Column x : t.columns.values()) {
        if (x.name.equalsIgnoreCase(name)) {
          return x;
        }
      }
    }
    return c;
  }

  private static String key(String name) {
    return name.toUpperCase(Locale.ROOT);
  }

  private void add(Box b) {
    boxes.add(b);
    byName.put(key(b.name), b);
  }

  public Box find(String name) {
    return name == null ? null : byName.get(key(name));
  }

  public int lineHeight() {
    return lineHeight;
  }

  // ------------------------------------------------------------------ wymiary i uklad

  /** Wymiary prostokatow wg czcionki */
  public void measure(Measure m) {
    lineHeight = m.lineHeight();
    markerWidth = m.width("PF", false) + PAD;
    for (Box b : boxes) {
      int w = m.width(b.name, true);
      int markerW = m.width("PF", false);
      for (Row r : b.rows) {
        w = Math.max(w, markerW + PAD + m.width(r.name, false) + PAD * 2 + m.width(r.type, false));
      }
      if (b.hidden > 0) {
        w = Math.max(w, m.width(hiddenText(b), false));
      }
      b.width = w + PAD * 2;
      int lines = 1 + b.rows.size() + (b.hidden > 0 ? 1 : 0);
      b.height = lines * lineHeight + PAD * 2 + (b.external ? 0 : 2);
    }
  }

  public static String hiddenText(Box b) {
    return "+ " + b.hidden + "...";
  }

  /** Uklad automatyczny (po measure) */
  public void layout() {
    Map<Box, List<Box>> parents = new HashMap<Box, List<Box>>();
    Map<Box, List<Box>> children = new HashMap<Box, List<Box>>();
    for (Box b : boxes) {
      parents.put(b, new ArrayList<Box>());
      children.put(b, new ArrayList<Box>());
    }
    for (Link l : links) {
      if (l.child != l.parent && !parents.get(l.child).contains(l.parent)) {
        parents.get(l.child).add(l.parent);
        children.get(l.parent).add(l.child);
      }
    }
    List<Box> connected = new ArrayList<Box>();
    List<Box> alone = new ArrayList<Box>();
    for (Box b : boxes) {
      if (parents.get(b).isEmpty() && children.get(b).isEmpty()) {
        alone.add(b);
      } else {
        connected.add(b);
      }
    }
    // warstwy: najdluzsza sciezka od tabel nadrzednych (cykle przerwane)
    Map<Box, Integer> memo = new HashMap<Box, Integer>();
    int maxLayer = 0;
    for (Box b : connected) {
      b.layer = layer(b, parents, memo, new HashSet<Box>());
      maxLayer = Math.max(maxLayer, b.layer);
    }
    List<List<Box>> layers = new ArrayList<List<Box>>();
    for (int i = 0; i <= maxLayer; i++) {
      layers.add(new ArrayList<Box>());
    }
    for (Box b : connected) {
      layers.get(b.layer).add(b);
    }
    for (List<Box> layer : layers) {
      Collections.sort(layer, BY_NAME);
      number(layer);
    }
    // kolejnosc w warstwach: srodki ciezkosci sasiadow (kilka przejsc w obie strony)
    for (int pass = 0; pass < 6; pass++) {
      if (pass % 2 == 0) {
        for (int i = 1; i < layers.size(); i++) {
          reorder(layers.get(i), parents, children, true);
        }
      } else {
        for (int i = layers.size() - 2; i >= 0; i--) {
          reorder(layers.get(i), parents, children, false);
        }
      }
    }
    // kolumny; wysoka warstwa dzielona na kilka kolumn
    int total = 0;
    for (Box b : boxes) {
      total += (b.width + GAP_X / 2) * (b.height + GAP_Y);
    }
    int maxHeight = Math.max(600, (int) Math.sqrt(total * 0.75));
    int x = MARGIN;
    int bottom = MARGIN;
    for (List<Box> layer : layers) {
      int y = MARGIN;
      int colWidth = 0;
      for (Box b : layer) {
        if (y > MARGIN && y + b.height > MARGIN + maxHeight) {
          x += colWidth + GAP_X / 2;
          y = MARGIN;
          colWidth = 0;
        }
        b.x = x;
        b.y = y;
        y += b.height + GAP_Y;
        colWidth = Math.max(colWidth, b.width);
        bottom = Math.max(bottom, b.y + b.height);
      }
      x += colWidth + GAP_X;
    }
    // tabele bez powiazan - wierszami pod spodem
    Collections.sort(alone, BY_NAME);
    int width = Math.max(x - GAP_X, 900);
    int ax = MARGIN;
    int ay = connected.isEmpty() ? MARGIN : bottom + GAP_Y * 2;
    int rowHeight = 0;
    for (Box b : alone) {
      if (ax > MARGIN && ax + b.width > width) {
        ax = MARGIN;
        ay += rowHeight + GAP_Y;
        rowHeight = 0;
      }
      b.x = ax;
      b.y = ay;
      ax += b.width + GAP_X / 3;
      rowHeight = Math.max(rowHeight, b.height);
    }
    route();
  }

  private static final Comparator<Box> BY_NAME = new Comparator<Box>() {
    public int compare(Box a, Box b) {
      return a.name.compareToIgnoreCase(b.name);
    }
  };

  private static int layer(Box b, Map<Box, List<Box>> parents, Map<Box, Integer> memo, Set<Box> stack) {
    Integer known = memo.get(b);
    if (known != null) {
      return known.intValue();
    }
    stack.add(b);
    int result = 0;
    for (Box p : parents.get(b)) {
      if (!stack.contains(p)) {
        result = Math.max(result, layer(p, parents, memo, stack) + 1);
      }
    }
    stack.remove(b);
    memo.put(b, Integer.valueOf(result));
    return result;
  }

  private static void number(List<Box> layer) {
    for (int i = 0; i < layer.size(); i++) {
      layer.get(i).order = i;
    }
  }

  private static void reorder(List<Box> layer, Map<Box, List<Box>> parents, Map<Box, List<Box>> children, boolean down) {
    for (Box b : layer) {
      double sum = 0;
      int count = 0;
      for (Box n : (down ? parents : children).get(b)) {
        sum += n.order;
        count++;
      }
      if (count > 0) {
        // srodek ciezkosci w skali tej warstwy, lekko wazony biezacym miejscem
        b.order = sum / count * 0.85 + b.order * 0.15;
      }
    }
    Collections.sort(layer, new Comparator<Box>() {
      public int compare(Box a, Box b) {
        return Double.compare(a.order, b.order);
      }
    });
    number(layer);
  }

  // ------------------------------------------------------------------ linie

  /** Wyznacza lamane wszystkich kluczy (po zmianie polozenia prostokatow) */
  public void route() {
    // przesuniecia pionowe linii wchodzacych w te sama strone prostokata
    Map<String, Integer> used = new HashMap<String, Integer>();
    for (Link l : links) {
      route(l, used);
    }
  }

  /** Wysokosc srodka wiersza kolumny (albo srodka naglowka) */
  int rowY(Box b, List<String> columns) {
    if (columns != null && !columns.isEmpty()) {
      for (int i = 0; i < b.rows.size(); i++) {
        if (b.rows.get(i).name.equalsIgnoreCase(columns.get(0))) {
          return b.y + PAD + 2 + (i + 1) * lineHeight + lineHeight / 2;
        }
      }
    }
    return b.y + PAD + lineHeight / 2;
  }

  private void route(Link l, Map<String, Integer> used) {
    Box c = l.child;
    Box p = l.parent;
    int cy = rowY(c, l.columns);
    int py = rowY(p, l.refColumns);
    if (c == p) {
      // klucz do tej samej tabeli - petla po prawej stronie
      int x0 = c.x + c.width;
      int out = x0 + 18 + 6 * bump(used, c.name + "/R");
      l.childSide = 1;
      l.parentSide = 1;
      l.path = new int[] {x0, cy, out, cy, out, py, x0, py};
      return;
    }
    if (c.x + c.width + 10 < p.x) {
      // nadrzedna po prawej
      l.childSide = 1;
      l.parentSide = -1;
      int x0 = c.x + c.width;
      int x1 = p.x;
      int[] g = channel(l, x0, x1, cy, py);
      int mx = g[0] + 5 * bump(used, "M" + g[0]) - 10;
      mx = Math.max(g[1], Math.min(g[2], mx));
      l.path = new int[] {x0, cy, mx, cy, mx, py, x1, py};
    } else if (p.x + p.width + 10 < c.x) {
      // nadrzedna po lewej (typowo)
      l.childSide = -1;
      l.parentSide = 1;
      int x0 = c.x;
      int x1 = p.x + p.width;
      int[] g = channel(l, x0, x1, cy, py);
      int mx = g[0] + 5 * bump(used, "M" + g[0]) - 10;
      mx = Math.max(g[1], Math.min(g[2], mx));
      l.path = new int[] {x0, cy, mx, cy, mx, py, x1, py};
    } else {
      // jedna nad druga - obejscie z prawej strony
      l.childSide = 1;
      l.parentSide = 1;
      int x0 = c.x + c.width;
      int x1 = p.x + p.width;
      int out = Math.max(x0, x1) + 18 + 6 * bump(used, "V" + Math.max(x0, x1));
      l.path = new int[] {x0, cy, out, cy, out, py, x1, py};
    }
  }

  /**
   * Polozenie pionowego odcinka lamanej miedzy x0 (krawedz podrzednej) i x1 (krawedz nadrzednej): srodek wolnego
   * pasa, w ktorym pion nie przecina innych prostokatow, a poziome odcinki (na wysokosci cy od podrzednej i py do
   * nadrzednej) przecinaja ich najmniej; przy remisie pas najblizszy srodka. Zwraca {x, min x, max x}.
   */
  private int[] channel(Link l, int x0, int x1, int cy, int py) {
    int lo = Math.min(x0, x1) + 8;
    int hi = Math.max(x0, x1) - 8;
    int mid = (x0 + x1) / 2;
    if (hi <= lo) {
      return new int[] {mid, mid, mid};
    }
    int top = Math.min(cy, py) - 2;
    int bottom = Math.max(cy, py) + 2;
    List<int[]> busy = new ArrayList<int[]>();
    for (Box b : boxes) {
      if (b != l.child && b != l.parent && b.y < bottom && b.y + b.height > top && b.x < hi && b.x + b.width > lo) {
        busy.add(new int[] {b.x - 6, b.x + b.width + 6});
      }
    }
    Collections.sort(busy, new Comparator<int[]>() {
      public int compare(int[] a, int[] b) {
        return Integer.compare(a[0], b[0]);
      }
    });
    List<int[]> free = new ArrayList<int[]>();
    int from = lo;
    for (int[] r : busy) {
      if (r[0] > from) {
        free.add(new int[] {from, Math.min(r[0], hi)});
      }
      from = Math.max(from, r[1]);
    }
    if (from < hi) {
      free.add(new int[] {from, hi});
    }
    if (free.isEmpty()) {
      free.add(new int[] {lo, hi});
    }
    int[] best = null;
    long bestScore = Long.MAX_VALUE;
    for (int[] f : free) {
      int x = Math.max(f[0], Math.min(f[1], mid));
      if (x != mid) {
        x = (f[0] + f[1]) / 2;
      }
      long score = 100000L * (crossings(l, x0, x, cy) + crossings(l, x, x1, py)) + Math.abs(x - mid);
      if (score < bestScore) {
        bestScore = score;
        best = new int[] {x, f[0], f[1]};
      }
    }
    return best;
  }

  /** Liczba prostokatow (poza koncami klucza) przecietych przez poziomy odcinek */
  private int crossings(Link l, int xa, int xb, int y) {
    int a = Math.min(xa, xb);
    int b = Math.max(xa, xb);
    int n = 0;
    for (Box x : boxes) {
      if (x != l.child && x != l.parent && x.x < b && x.x + x.width > a && x.y - 2 < y && x.y + x.height + 2 > y) {
        n++;
      }
    }
    return n;
  }

  private static int bump(Map<String, Integer> used, String key) {
    Integer n = used.get(key);
    int v = n == null ? 0 : n.intValue();
    used.put(key, Integer.valueOf(v + 1));
    return v;
  }

  /** Prostokat obejmujacy diagram (szerokosc, wysokosc) */
  public int[] size() {
    int w = 0;
    int h = 0;
    for (Box b : boxes) {
      w = Math.max(w, b.x + b.width);
      h = Math.max(h, b.y + b.height);
    }
    for (Link l : links) {
      for (int i = 0; i < l.path.length; i += 2) {
        w = Math.max(w, l.path[i]);
        h = Math.max(h, l.path[i + 1]);
      }
    }
    return new int[] {w + MARGIN, h + MARGIN};
  }

  /** Prostokat pod punktem (ostatni narysowany - na wierzchu) */
  public Box boxAt(int x, int y) {
    for (int i = boxes.size() - 1; i >= 0; i--) {
      if (boxes.get(i).contains(x, y)) {
        return boxes.get(i);
      }
    }
    return null;
  }

  /** Klucz obcy przy punkcie (odleglosc od lamanej do tol) */
  public Link linkAt(int x, int y, int tol) {
    for (Link l : links) {
      for (int i = 0; i + 3 < l.path.length; i += 2) {
        if (distance(x, y, l.path[i], l.path[i + 1], l.path[i + 2], l.path[i + 3]) <= tol) {
          return l;
        }
      }
    }
    return null;
  }

  private static double distance(int px, int py, int x0, int y0, int x1, int y1) {
    double dx = x1 - x0;
    double dy = y1 - y0;
    double len = dx * dx + dy * dy;
    double t = len == 0 ? 0 : Math.max(0, Math.min(1, ((px - x0) * dx + (py - y0) * dy) / len));
    double ex = x0 + t * dx - px;
    double ey = y0 + t * dy - py;
    return Math.sqrt(ex * ex + ey * ey);
  }

  /** Prostokat na wierzch (rysowany ostatni) */
  public void toFront(Box b) {
    if (boxes.remove(b)) {
      boxes.add(b);
    }
  }

  /** Klucze obce tabeli (wychodzace i wchodzace) */
  public List<Link> linksOf(Box b) {
    List<Link> result = new ArrayList<Link>();
    for (Link l : links) {
      if (l.child == b || l.parent == b) {
        result.add(l);
      }
    }
    return result;
  }

  // ------------------------------------------------------------------ SVG

  /** Kolory rysunku */
  public static class Colors {
    public String background = "#ffffff";
    public String box = "#ffffff";
    public String header = "#dbe6f4";
    public String external = "#eeeeee";
    public String border = "#5a7398";
    public String text = "#1a1a1a";
    public String muted = "#7a7a7a";
    public String key = "#b8860b";
    public String line = "#4a6a9a";

    public static Colors dark() {
      Colors c = new Colors();
      c.background = "#1e1f22";
      c.box = "#2b2d30";
      c.header = "#2f4466";
      c.external = "#3a3a3a";
      c.border = "#7f9cc8";
      c.text = "#dfe1e5";
      c.muted = "#9a9a9a";
      c.key = "#e0b040";
      c.line = "#8fb0e0";
      return c;
    }
  }

  /**
   * Rysunek SVG (po measure/layout - te same wspolrzedne co w oknie).
   * @param fontFamily czcionka (jak w oknie, zeby szerokosci tekstu pasowaly)
   */
  public String svg(Colors k, String fontFamily, int fontSize) {
    int[] size = size();
    StringBuilder sb = new StringBuilder(64 * 1024);
    sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
    sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(size[0]).append("\" height=\"").append(size[1])
      .append("\" viewBox=\"0 0 ").append(size[0]).append(' ').append(size[1]).append("\" font-family=\"")
      .append(xml(fontFamily)).append(", sans-serif\" font-size=\"").append(fontSize).append("\">\n");
    if (title != null) {
      sb.append("<title>").append(xml(title)).append("</title>\n");
    }
    sb.append("<rect width=\"100%\" height=\"100%\" fill=\"").append(k.background).append("\"/>\n");
    for (Link l : links) {
      sb.append("<g><title>").append(xml(linkText(l))).append("</title><polyline fill=\"none\" stroke=\"").append(k.line)
        .append("\" stroke-width=\"1.2\"").append(l.mandatory ? "" : " stroke-dasharray=\"5,3\"").append(" points=\"");
      for (int i = 0; i < l.path.length; i += 2) {
        sb.append(i > 0 ? " " : "").append(l.path[i]).append(',').append(l.path[i + 1]);
      }
      sb.append("\"/>");
      for (int[] seg : ends(l)) {
        sb.append("<line x1=\"").append(seg[0]).append("\" y1=\"").append(seg[1]).append("\" x2=\"").append(seg[2])
          .append("\" y2=\"").append(seg[3]).append("\" stroke=\"").append(k.line).append("\" stroke-width=\"1.2\"/>");
      }
      sb.append("</g>\n");
    }
    int lh = lineHeight;
    int base = lh - Math.max(3, lh / 4);
    for (Box b : boxes) {
      sb.append("<g>");
      if (b.comment != null && b.comment.length() > 0) {
        sb.append("<title>").append(xml(b.name + " - " + b.comment)).append("</title>");
      }
      sb.append("<rect x=\"").append(b.x).append("\" y=\"").append(b.y).append("\" width=\"").append(b.width)
        .append("\" height=\"").append(b.height).append("\" rx=\"3\" fill=\"").append(b.external ? k.external : k.box)
        .append("\" stroke=\"").append(k.border).append("\"").append(b.external ? " stroke-dasharray=\"4,3\"" : "").append("/>");
      if (!b.external) {
        int hh = PAD + lh;
        sb.append("<path d=\"M").append(b.x).append(',').append(b.y + hh).append(" V").append(b.y + 3).append(" Q")
          .append(b.x).append(',').append(b.y).append(' ').append(b.x + 3).append(',').append(b.y).append(" H")
          .append(b.x + b.width - 3).append(" Q").append(b.x + b.width).append(',').append(b.y).append(' ')
          .append(b.x + b.width).append(',').append(b.y + 3).append(" V").append(b.y + hh).append(" Z\" fill=\"")
          .append(k.header).append("\" stroke=\"").append(k.border).append("\"/>");
      }
      sb.append("<text x=\"").append(b.x + PAD).append("\" y=\"").append(b.y + PAD + base).append("\" font-weight=\"bold\" fill=\"")
        .append(b.external ? k.muted : k.text).append("\">").append(xml(b.name)).append("</text>");
      int y = b.y + PAD + 2 + lh;
      for (Row r : b.rows) {
        String m = r.marker();
        if (m.length() > 0) {
          sb.append("<text x=\"").append(b.x + PAD).append("\" y=\"").append(y + base).append("\" fill=\"").append(k.key)
            .append("\" font-size=\"").append(Math.max(8, fontSize - 2)).append("\">").append(m).append("</text>");
        }
        sb.append("<text x=\"").append(b.x + PAD + markerWidth).append("\" y=\"").append(y + base).append("\" fill=\"")
          .append(k.text).append("\"").append(r.pk ? " font-weight=\"bold\"" : "").append(r.notNull ? "" : " font-style=\"italic\"")
          .append(">").append(xml(r.name)).append("</text>");
        sb.append("<text x=\"").append(b.x + b.width - PAD).append("\" y=\"").append(y + base)
          .append("\" text-anchor=\"end\" fill=\"").append(k.muted).append("\">").append(xml(r.type)).append("</text>");
        y += lh;
      }
      if (b.hidden > 0) {
        sb.append("<text x=\"").append(b.x + PAD).append("\" y=\"").append(y + base).append("\" fill=\"").append(k.muted)
          .append("\">").append(xml(hiddenText(b))).append("</text>");
      }
      sb.append("</g>\n");
    }
    sb.append("</svg>\n");
    return sb.toString();
  }

  /** szerokosc kolumny znacznika PK/FK (ustawiana przy measure przez okno; SVG uzywa tej samej) */
  public int markerWidth = 24;

  /** Opis klucza: nazwa, tabela(kolumny) -> tabela(kolumny) */
  public static String linkText(Link l) {
    return (l.name == null ? "" : l.name + ": ") + l.child.name + "(" + join(l.columns) + ") -> " + l.parent.name
      + "(" + join(l.refColumns) + ")";
  }

  private static String join(List<String> list) {
    StringBuilder sb = new StringBuilder();
    for (String s : list) {
      sb.append(sb.length() > 0 ? ", " : "").append(s);
    }
    return sb.toString();
  }

  /**
   * Znaczniki koncow linii: kurza lapka przy tabeli podrzednej, kreska (jeden) przy nadrzednej;
   * odcinki x0,y0,x1,y1.
   */
  public static List<int[]> ends(Link l) {
    List<int[]> list = new ArrayList<int[]>();
    int[] p = l.path;
    if (p.length < 4) {
      return list;
    }
    // kurza lapka: trzy odcinki od punktu na linii (10 px od prostokata) do krawedzi prostokata
    int x0 = p[0];
    int y0 = p[1];
    int s = l.childSide;
    list.add(new int[] {x0 + 10 * s, y0, x0, y0 - 5});
    list.add(new int[] {x0 + 10 * s, y0, x0, y0 + 5});
    list.add(new int[] {x0 + 12 * s, y0 - 5, x0 + 12 * s, y0 + 5});
    // jeden po stronie nadrzednej
    int xn = p[p.length - 2];
    int yn = p[p.length - 1];
    int t = l.parentSide;
    list.add(new int[] {xn + 6 * t, yn - 5, xn + 6 * t, yn + 5});
    list.add(new int[] {xn + 10 * t, yn - 5, xn + 10 * t, yn + 5});
    return list;
  }

  static String xml(String s) {
    if (s == null) {
      return "";
    }
    StringBuilder sb = new StringBuilder(s.length());
    for (int i = 0; i < s.length(); i++) {
      char ch = s.charAt(i);
      switch (ch) {
        case '<':
          sb.append("&lt;");
          break;
        case '>':
          sb.append("&gt;");
          break;
        case '&':
          sb.append("&amp;");
          break;
        case '"':
          sb.append("&quot;");
          break;
        default:
          if (ch >= 0x20 || ch == '\n' || ch == '\r' || ch == '\t') {
            sb.append(ch);
          }
      }
    }
    return sb.toString();
  }

  /** Statystyka do paska stanu: tabele, klucze obce */
  public Map<String, Integer> stats() {
    Map<String, Integer> m = new LinkedHashMap<String, Integer>();
    int tables = 0;
    for (Box b : boxes) {
      if (!b.external) {
        tables++;
      }
    }
    m.put("tables", Integer.valueOf(tables));
    m.put("links", Integer.valueOf(links.size()));
    return m;
  }
}

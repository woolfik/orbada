package pl.mpak.orbada.datamove.schema;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import pl.mpak.orbada.datamove.OrbadaDataMovePlugin;
import pl.mpak.orbada.datamove.schema.SchemaModel.Code;
import pl.mpak.orbada.datamove.schema.SchemaModel.Column;
import pl.mpak.orbada.datamove.schema.SchemaModel.Constraint;
import pl.mpak.orbada.datamove.schema.SchemaModel.Index;
import pl.mpak.orbada.datamove.schema.SchemaModel.Schema;
import pl.mpak.orbada.datamove.schema.SchemaModel.Sequence;
import pl.mpak.orbada.datamove.schema.SchemaModel.Table;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/**
 * ORBADA (I22): dokumentacja schematu jako jeden samodzielny plik HTML (bez zewnetrznych zasobow) - spis tresci,
 * tabele z kolumnami, kluczami (linki do tabel wskazywanych i wskazujacych), ograniczeniami i indeksami, widoki
 * z kolumnami i zapytaniem, sekwencje i kod. Komentarze z bazy, filtr nazw, jasny i ciemny wyglad wg systemu.
 */
public class SchemaDoc {

  private final static StringManager stringManager = StringManagerFactory.getStringManager(OrbadaDataMovePlugin.class);

  private static String msg(String key, Object... args) {
    return args.length == 0 ? stringManager.getString(key) : stringManager.getString(key, args);
  }

  private final Schema s;
  private final String database;
  private final Date date;
  private final StringBuilder sb = new StringBuilder(64 * 1024);
  private final Map<String, String> tableIds = new HashMap<String, String>();
  private final Map<String, String> codeIds = new HashMap<String, String>();
  private final Map<String, String> sequenceIds = new HashMap<String, String>();
  /** tabela wskazywana -> klucze obce innych tabel */
  private final Map<String, List<Object[]>> referencedBy = new HashMap<String, List<Object[]>>();

  private SchemaDoc(Schema s, String database, Date date) {
    this.s = s;
    this.database = database;
    this.date = date;
  }

  /**
   * @param database opis bazy (np. nazwa i wersja produktu) albo null
   * @param date data utworzenia albo null (biezaca)
   */
  public static String html(Schema s, String database, Date date) {
    return new SchemaDoc(s, database, date == null ? new Date() : date).build();
  }

  // ------------------------------------------------------------------ pomocnicze

  static String esc(String text) {
    if (text == null) {
      return "";
    }
    StringBuilder r = new StringBuilder(text.length() + 16);
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      switch (c) {
        case '&': r.append("&amp;"); break;
        case '<': r.append("&lt;"); break;
        case '>': r.append("&gt;"); break;
        case '"': r.append("&quot;"); break;
        case '\'': r.append("&#39;"); break;
        default: r.append(c);
      }
    }
    return r.toString();
  }

  /** Komentarz z zachowaniem podzialu linii */
  private static String comment(String text) {
    return esc(text).replace("\r\n", "\n").replace("\n", "<br>");
  }

  private SchemaDoc a(String text) {
    sb.append(text);
    return this;
  }

  private SchemaDoc e(String text) {
    sb.append(esc(text));
    return this;
  }

  private String tableLink(String table) {
    String id = tableIds.get(table);
    return id == null ? esc(table) : "<a href=\"#" + id + "\">" + esc(table) + "</a>";
  }

  private static String join(List<String> list) {
    StringBuilder r = new StringBuilder();
    for (String x : list) {
      r.append(r.length() == 0 ? "" : ", ").append(x);
    }
    return r.toString();
  }

  private List<Code> views() {
    List<Code> list = new ArrayList<Code>();
    for (Code c : s.code.values()) {
      if (SchemaModel.VIEW.equals(c.type)) {
        list.add(c);
      }
    }
    return list;
  }

  /** Kod pogrupowany wg rodzaju w kolejnosci SchemaLoader.CODE_TYPES */
  private Map<String, List<Code>> codeByType() {
    Map<String, List<Code>> map = new LinkedHashMap<String, List<Code>>();
    for (String type : SchemaLoader.CODE_TYPES) {
      List<Code> list = new ArrayList<Code>();
      for (Code c : s.code.values()) {
        if (type.equals(c.type)) {
          list.add(c);
        }
      }
      if (!list.isEmpty()) {
        map.put(type, list);
      }
    }
    return map;
  }

  // ------------------------------------------------------------------ budowa

  private String build() {
    int n = 0;
    for (Table t : s.tables.values()) {
      tableIds.put(t.name, "t" + (++n));
      for (Constraint c : t.constraints) {
        if (c.kind == SchemaModel.FOREIGN && c.refSchema == null && c.refTable != null) {
          List<Object[]> list = referencedBy.get(c.refTable);
          if (list == null) {
            list = new ArrayList<Object[]>();
            referencedBy.put(c.refTable, list);
          }
          list.add(new Object[] {t, c});
        }
      }
    }
    n = 0;
    for (Code c : s.code.values()) {
      codeIds.put(c.type + "/" + c.name, "c" + (++n));
    }
    n = 0;
    for (Sequence q : s.sequences.values()) {
      sequenceIds.put(q.name, "s" + (++n));
    }
    String title = msg("sdoc-title", s.label());
    a("<!DOCTYPE html>\n<html>\n<head>\n<meta charset=\"UTF-8\">\n");
    a("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n");
    a("<meta name=\"generator\" content=\"ORBADA\">\n");
    a("<title>").e(title).a("</title>\n");
    style();
    a("</head>\n<body>\n<header>\n<h1>").e(title).a("</h1>\n<p class=\"meta\">");
    if (database != null && database.length() > 0) {
      e(database).a(" &middot; ");
    }
    e(msg("sdoc-generated", new SimpleDateFormat("yyyy-MM-dd HH:mm").format(date))).a("</p>\n");
    a("<input id=\"filter\" type=\"search\" placeholder=\"").e(msg("sdoc-filter")).a("\" oninput=\"filterDoc(this.value)\">\n");
    a("</header>\n<main>\n");
    toc();
    tables();
    viewsSection();
    sequences();
    code();
    a("</main>\n");
    script();
    a("</body>\n</html>\n");
    return sb.toString();
  }

  private void style() {
    a("<style>\n"
      + ":root{--bg:#fff;--fg:#1d1f23;--muted:#5f6670;--line:#d9dde3;--head:#f2f4f7;--link:#1a5fb4;--code:#f6f8fa;--pk:#9a6700;--fk:#1a7f37}\n"
      + "@media (prefers-color-scheme:dark){:root{--bg:#1e1f22;--fg:#dfe1e5;--muted:#9da3ab;--line:#3c3f44;--head:#2b2d31;--link:#78b0ff;--code:#26282c;--pk:#e3b341;--fk:#56d364}}\n"
      + "*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--fg);font:14px/1.45 system-ui,-apple-system,'Segoe UI',sans-serif}\n"
      + "header{position:sticky;top:0;z-index:1;background:var(--bg);border-bottom:1px solid var(--line);padding:12px 16px}\n"
      + "h1{font-size:20px;margin:0 0 4px}h2{font-size:18px;margin:28px 0 8px;border-bottom:1px solid var(--line);padding-bottom:4px}\n"
      + "h3{font-size:16px;margin:0 0 6px}h4{font-size:13px;margin:12px 0 4px;color:var(--muted);text-transform:uppercase;letter-spacing:.04em}\n"
      + ".meta{margin:0 0 8px;color:var(--muted)}main{padding:0 16px 32px;max-width:1200px}\n"
      + "#filter{width:100%;max-width:420px;padding:6px 8px;border:1px solid var(--line);border-radius:4px;background:var(--bg);color:var(--fg);font:inherit}\n"
      + "a{color:var(--link);text-decoration:none}a:hover{text-decoration:underline}\n"
      + "section.obj{margin:18px 0;padding:12px 14px;border:1px solid var(--line);border-radius:6px;scroll-margin-top:110px}\n"
      + ".kind{color:var(--muted);font-weight:normal;font-size:13px;margin-left:6px}.comment{margin:0 0 8px}\n"
      + ".wrap{overflow-x:auto}table{border-collapse:collapse;width:100%;margin:4px 0}th,td{border:1px solid var(--line);padding:4px 6px;text-align:left;vertical-align:top}\n"
      + "th{background:var(--head);font-weight:600}td.n{text-align:right;color:var(--muted);width:1%}code,pre{font:12.5px/1.4 Consolas,'Courier New',monospace}\n"
      + "pre{background:var(--code);border:1px solid var(--line);border-radius:4px;padding:8px;overflow-x:auto;white-space:pre;margin:4px 0}\n"
      + ".pk{color:var(--pk);font-weight:600}.fk{color:var(--fk);font-weight:600}.muted{color:var(--muted)}\n"
      + "ul.toc{columns:3 240px;margin:4px 0 8px;padding-left:18px}ul.toc li{break-inside:avoid}\n"
      + "details summary{cursor:pointer}.hidden{display:none}\n"
      + "</style>\n");
  }

  private void script() {
    a("<script>\nfunction filterDoc(v){v=v.toLowerCase();"
      + "document.querySelectorAll('[data-name]').forEach(function(e){"
      + "e.classList.toggle('hidden',v.length>0&&e.getAttribute('data-name').toLowerCase().indexOf(v)<0);});}\n</script>\n");
  }

  private void tocItem(String id, String name, String note) {
    a("<li data-name=\"").e(name).a("\"><a href=\"#").a(id).a("\">").e(name).a("</a>");
    if (note != null && note.length() > 0) {
      String first = note.replace("\r", "").split("\n")[0];
      a(" <span class=\"muted\">&ndash; ").e(first.length() > 80 ? first.substring(0, 77) + "..." : first).a("</span>");
    }
    a("</li>\n");
  }

  private void toc() {
    a("<h2>").e(msg("sdoc-contents")).a("</h2>\n");
    List<Code> views = views();
    a("<p>").e(msg("sdoc-counts", s.tables.size(), views.size(), s.sequences.size(), s.code.size() - views.size())).a("</p>\n");
    if (!s.tables.isEmpty()) {
      a("<h4>").e(msg("sdoc-tables")).a("</h4>\n<ul class=\"toc\">\n");
      for (Table t : s.tables.values()) {
        tocItem(tableIds.get(t.name), t.name, t.comment);
      }
      a("</ul>\n");
    }
    if (!views.isEmpty()) {
      a("<h4>").e(msg("sdoc-views")).a("</h4>\n<ul class=\"toc\">\n");
      for (Code v : views) {
        tocItem(codeIds.get(v.type + "/" + v.name), v.name, v.comment);
      }
      a("</ul>\n");
    }
    if (!s.sequences.isEmpty()) {
      a("<h4>").e(msg("sdoc-sequences")).a("</h4>\n<ul class=\"toc\">\n");
      for (Sequence q : s.sequences.values()) {
        tocItem(sequenceIds.get(q.name), q.name, null);
      }
      a("</ul>\n");
    }
    for (Map.Entry<String, List<Code>> e : codeByType().entrySet()) {
      a("<h4>").e(e.getKey()).a("</h4>\n<ul class=\"toc\">\n");
      for (Code c : e.getValue()) {
        tocItem(codeIds.get(c.type + "/" + c.name), c.name, null);
      }
      a("</ul>\n");
    }
    if (!s.hiddenCode.isEmpty()) {
      a("<p class=\"muted\">").e(msg("sdoc-hidden", join(new ArrayList<String>(s.hiddenCode)))).a("</p>\n");
    }
  }

  private void tables() {
    if (s.tables.isEmpty()) {
      return;
    }
    a("<h2>").e(msg("sdoc-tables")).a("</h2>\n");
    for (Table t : s.tables.values()) {
      table(t);
    }
  }

  private void table(Table t) {
    Set<String> pk = new HashSet<String>();
    Set<String> uk = new HashSet<String>();
    Map<String, Constraint> fk = new HashMap<String, Constraint>();
    for (Constraint c : t.constraints) {
      for (String col : c.columns) {
        if (c.kind == SchemaModel.PRIMARY) {
          pk.add(col);
        } else if (c.kind == SchemaModel.UNIQUE) {
          uk.add(col);
        } else if (c.kind == SchemaModel.FOREIGN && !fk.containsKey(col)) {
          fk.put(col, c);
        }
      }
    }
    a("<section class=\"obj\" id=\"").a(tableIds.get(t.name)).a("\" data-name=\"").e(t.name).a("\">\n");
    a("<h3>").e(t.name).a("<span class=\"kind\">").e(msg("sdoc-table")).a("</span></h3>\n");
    if (t.comment != null) {
      a("<p class=\"comment\">").a(comment(t.comment)).a("</p>\n");
    }
    a("<div class=\"wrap\"><table>\n<tr><th>#</th><th>").e(msg("sdoc-col-name")).a("</th><th>").e(msg("sdoc-col-type"))
      .a("</th><th>").e(msg("sdoc-col-null")).a("</th><th>").e(msg("sdoc-col-default")).a("</th><th>")
      .e(msg("sdoc-col-key")).a("</th><th>").e(msg("sdoc-col-comment")).a("</th></tr>\n");
    int no = 0;
    for (Column c : t.columns.values()) {
      a("<tr><td class=\"n\">").a(String.valueOf(++no)).a("</td><td><code>").e(c.name).a("</code></td><td><code>").e(c.type)
        .a("</code></td><td>").a(c.nullable ? "" : "NOT NULL").a("</td><td><code>").e(columnDefault(c)).a("</code></td><td>");
      List<String> keys = new ArrayList<String>();
      if (pk.contains(c.name)) {
        keys.add("<span class=\"pk\">PK</span>");
      }
      if (fk.containsKey(c.name)) {
        keys.add("<span class=\"fk\">FK</span> &rarr; " + refTarget(fk.get(c.name)));
      }
      if (uk.contains(c.name)) {
        keys.add("UK");
      }
      a(join(keys)).a("</td><td>").a(comment(c.comment)).a("</td></tr>\n");
    }
    a("</table></div>\n");
    constraints(t);
    indexes(t);
    List<Object[]> refs = referencedBy.get(t.name);
    if (refs != null) {
      a("<h4>").e(msg("sdoc-referenced-by")).a("</h4>\n<ul>\n");
      for (Object[] r : refs) {
        Table from = (Table) r[0];
        Constraint c = (Constraint) r[1];
        a("<li>").a(tableLink(from.name)).a(" (").e(join(c.columns)).a(")");
        if (!c.generatedName) {
          a(" <span class=\"muted\">").e(c.name).a("</span>");
        }
        a("</li>\n");
      }
      a("</ul>\n");
    }
    a("</section>\n");
  }

  private static String columnDefault(Column c) {
    if (c.identity != null) {
      return "GENERATED " + c.identity + " AS IDENTITY";
    }
    if (c.virtual != null) {
      return "AS (" + c.virtual + ")";
    }
    return c.defaultValue == null ? "" : c.defaultValue;
  }

  private String refTarget(Constraint c) {
    String target = c.refSchema == null ? tableLink(c.refTable) : esc(c.refSchema + "." + c.refTable);
    return target + (c.refColumns.isEmpty() ? "" : " (" + esc(join(c.refColumns)) + ")");
  }

  private void constraints(Table t) {
    if (t.constraints.isEmpty()) {
      return;
    }
    a("<h4>").e(msg("sdoc-constraints")).a("</h4>\n<div class=\"wrap\"><table>\n<tr><th>").e(msg("sdoc-col-name")).a("</th><th>")
      .e(msg("sdoc-col-kind")).a("</th><th>").e(msg("sdoc-col-definition")).a("</th></tr>\n");
    for (char kind : new char[] {SchemaModel.PRIMARY, SchemaModel.UNIQUE, SchemaModel.FOREIGN, SchemaModel.CHECK}) {
      for (Constraint c : t.constraints) {
        if (c.kind != kind) {
          continue;
        }
        a("<tr><td><code>").e(c.name).a("</code>").a(c.generatedName ? " <span class=\"muted\">(" + esc(msg("sdoc-generated-name")) + ")</span>" : "")
          .a("</td><td>");
        switch (kind) {
          case SchemaModel.PRIMARY:
            a("<span class=\"pk\">PRIMARY KEY</span></td><td><code>").e(join(c.columns)).a("</code>");
            break;
          case SchemaModel.UNIQUE:
            a("UNIQUE</td><td><code>").e(join(c.columns)).a("</code>");
            break;
          case SchemaModel.FOREIGN:
            a("<span class=\"fk\">FOREIGN KEY</span></td><td><code>").e(join(c.columns)).a("</code> &rarr; ").a(refTarget(c));
            if (c.deleteRule != null) {
              a(" ON DELETE ").e(c.deleteRule);
            }
            break;
          default:
            a("CHECK</td><td><code>").e(c.condition).a("</code>");
        }
        a("</td></tr>\n");
      }
    }
    a("</table></div>\n");
  }

  private void indexes(Table t) {
    if (t.indexes.isEmpty()) {
      return;
    }
    a("<h4>").e(msg("sdoc-indexes")).a("</h4>\n<div class=\"wrap\"><table>\n<tr><th>").e(msg("sdoc-col-name")).a("</th><th>")
      .e(msg("sdoc-col-kind")).a("</th><th>").e(msg("sdoc-col-columns")).a("</th></tr>\n");
    for (Index i : t.indexes) {
      a("<tr><td><code>").e(i.name).a("</code></td><td>").a(i.unique ? "UNIQUE" : i.bitmap ? "BITMAP" : "").a("</td><td><code>")
        .e(join(i.columns)).a("</code></td></tr>\n");
    }
    a("</table></div>\n");
  }

  private void viewsSection() {
    List<Code> views = views();
    if (views.isEmpty()) {
      return;
    }
    a("<h2>").e(msg("sdoc-views")).a("</h2>\n");
    for (Code v : views) {
      a("<section class=\"obj\" id=\"").a(codeIds.get(v.type + "/" + v.name)).a("\" data-name=\"").e(v.name).a("\">\n");
      a("<h3>").e(v.name).a("<span class=\"kind\">").e(msg("sdoc-view")).a("</span></h3>\n");
      if (v.comment != null) {
        a("<p class=\"comment\">").a(comment(v.comment)).a("</p>\n");
      }
      if (!v.columnInfo.isEmpty()) {
        a("<div class=\"wrap\"><table>\n<tr><th>#</th><th>").e(msg("sdoc-col-name")).a("</th><th>").e(msg("sdoc-col-type"))
          .a("</th><th>").e(msg("sdoc-col-comment")).a("</th></tr>\n");
        int no = 0;
        for (Column c : v.columnInfo) {
          a("<tr><td class=\"n\">").a(String.valueOf(++no)).a("</td><td><code>").e(c.name).a("</code></td><td><code>").e(c.type)
            .a("</code></td><td>").a(comment(c.comment)).a("</td></tr>\n");
        }
        a("</table></div>\n");
      } else if (!v.columns.isEmpty()) {
        a("<p><code>").e(join(v.columns)).a("</code></p>\n");
      }
      if (v.text != null) {
        a("<h4>").e(msg("sdoc-query")).a("</h4>\n<pre>").e(v.text).a("</pre>\n");
      }
      a("</section>\n");
    }
  }

  private void sequences() {
    if (s.sequences.isEmpty()) {
      return;
    }
    a("<h2>").e(msg("sdoc-sequences")).a("</h2>\n<div class=\"wrap\"><table>\n<tr><th>").e(msg("sdoc-col-name")).a("</th><th>")
      .e(msg("sdoc-seq-increment")).a("</th><th>").e(msg("sdoc-seq-min")).a("</th><th>").e(msg("sdoc-seq-max")).a("</th><th>")
      .e(msg("sdoc-seq-last")).a("</th><th>").e(msg("sdoc-seq-cache")).a("</th><th>").e(msg("sdoc-seq-options")).a("</th></tr>\n");
    for (Sequence q : s.sequences.values()) {
      a("<tr id=\"").a(sequenceIds.get(q.name)).a("\" data-name=\"").e(q.name).a("\"><td><code>").e(q.name).a("</code></td><td>")
        .e(String.valueOf(q.increment)).a("</td><td>").e(String.valueOf(q.minValue)).a("</td><td>").e(String.valueOf(q.maxValue))
        .a("</td><td>").e(q.lastNumber == null ? "" : q.lastNumber.toString()).a("</td><td>").a(q.cache > 0 ? String.valueOf(q.cache) : "NOCACHE")
        .a("</td><td>").a(q.cycle ? "CYCLE" : "").a(q.cycle && q.order ? ", " : "").a(q.order ? "ORDER" : "").a("</td></tr>\n");
    }
    a("</table></div>\n");
  }

  private void code() {
    Map<String, List<Code>> byType = codeByType();
    if (byType.isEmpty()) {
      return;
    }
    a("<h2>").e(msg("sdoc-code")).a("</h2>\n");
    for (Map.Entry<String, List<Code>> e : byType.entrySet()) {
      for (Code c : e.getValue()) {
        a("<section class=\"obj\" id=\"").a(codeIds.get(c.type + "/" + c.name)).a("\" data-name=\"").e(c.name).a("\">\n");
        a("<h3>").e(c.name).a("<span class=\"kind\">").e(c.type).a("</span></h3>\n");
        if (c.text != null) {
          a("<details><summary>").e(msg("sdoc-source")).a("</summary>\n<pre>").e(c.text).a("</pre></details>\n");
        }
        a("</section>\n");
      }
    }
  }

}

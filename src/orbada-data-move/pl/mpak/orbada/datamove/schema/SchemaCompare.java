package pl.mpak.orbada.datamove.schema;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import pl.mpak.orbada.datamove.schema.SchemaModel.Code;
import pl.mpak.orbada.datamove.schema.SchemaModel.Column;
import pl.mpak.orbada.datamove.schema.SchemaModel.Constraint;
import pl.mpak.orbada.datamove.schema.SchemaModel.Index;
import pl.mpak.orbada.datamove.schema.SchemaModel.Schema;
import pl.mpak.orbada.datamove.schema.SchemaModel.Sequence;
import pl.mpak.orbada.datamove.schema.SchemaModel.Table;

/**
 * ORBADA (I1): porownanie schematu zrodlowego (wzorca) z docelowym i skrypt, ktory doprowadza cel do postaci zrodla.
 * Kazda roznica ma wlasne polecenia z faza (kolejnosc w skrypcie) i znacznik "uwzglednij";
 * obiekty nadmiarowe w celu (DROP) domyslnie nie sa uwzgledniane.
 */
public class SchemaCompare {

  /** tylko w zrodle - utworzyc */
  public static final int MISSING = 1;
  /** tylko w celu - usunac */
  public static final int EXTRA = 2;
  /** rozne */
  public static final int CHANGED = 3;

  // fazy skryptu
  static final int P_SEQUENCE = 10;
  static final int P_DROP_FK = 20;
  static final int P_DROP_CONSTRAINT = 30;
  static final int P_DROP_INDEX = 35;
  static final int P_TABLE = 40;
  static final int P_COLUMN = 50;
  static final int P_CONSTRAINT = 60;
  static final int P_INDEX = 65;
  static final int P_FK = 70;
  static final int P_VIEW = 80;
  static final int P_CODE = 90;
  static final int P_DROP_CODE = 110;
  static final int P_DROP_VIEW = 120;
  static final int P_DROP_COLUMN = 130;
  static final int P_DROP_TABLE = 140;
  static final int P_DROP_SEQUENCE = 150;

  public static class Statement {
    public final int phase;
    public final String sql;
    /** blok PL/SQL - konczony linia "/" */
    public final boolean plsql;

    Statement(int phase, String sql, boolean plsql) {
      this.phase = phase;
      this.sql = sql;
      this.plsql = plsql;
    }

    boolean comment() {
      return sql.startsWith("--");
    }
  }

  public static class Difference {
    /** TABLE, COLUMN, CONSTRAINT, INDEX, SEQUENCE, VIEW, PACKAGE... */
    public String type;
    /** tabela kolumny / ograniczenia / indeksu */
    public String table;
    public String name;
    public int state;
    public String detail;
    public String sourceDdl;
    public String targetDdl;
    public final List<Statement> statements = new ArrayList<Statement>();
    public boolean selected;

    public String objectName() {
      return table == null ? name : table + "." + name;
    }

    void add(int phase, String sql) {
      if (sql != null) {
        statements.add(new Statement(phase, sql, false));
      }
    }

    void addPlsql(int phase, String sql) {
      statements.add(new Statement(phase, sql, true));
    }
  }

  private final SchemaDdl ddl;
  private final List<Difference> diffs = new ArrayList<Difference>();

  private SchemaCompare(SchemaDdl ddl) {
    this.ddl = ddl;
  }

  public static List<Difference> compare(Schema src, Schema tgt, SchemaDdl ddl) {
    SchemaCompare c = new SchemaCompare(ddl);
    c.tables(src, tgt);
    c.sequences(src, tgt);
    c.code(src, tgt);
    for (Difference d : c.diffs) {
      d.selected = d.state != EXTRA;
    }
    return c.diffs;
  }

  private Difference diff(String type, String table, String name, int state, String detail) {
    Difference d = new Difference();
    d.type = type;
    d.table = table;
    d.name = name;
    d.state = state;
    d.detail = detail;
    diffs.add(d);
    return d;
  }

  // ------------------------------------------------------------------ tabele

  private void tables(Schema src, Schema tgt) {
    for (Table s : src.tables.values()) {
      Table t = tgt.tables.get(s.name);
      if (t == null) {
        Difference d = diff("TABLE", null, s.name, MISSING, null);
        d.sourceDdl = ddl.tablePreview(s);
        d.add(P_TABLE, ddl.createTable(s));
        for (Constraint c : s.constraints) {
          d.add(c.kind == SchemaModel.FOREIGN ? P_FK : P_CONSTRAINT, ddl.addConstraint(s, c));
        }
        for (Index i : s.indexes) {
          d.add(P_INDEX, ddl.createIndex(s, i));
        }
      } else {
        columns(s, t);
        constraints(s, t);
        indexes(s, t);
      }
    }
    for (Table t : tgt.tables.values()) {
      if (!src.tables.containsKey(t.name)) {
        Difference d = diff("TABLE", null, t.name, EXTRA, null);
        d.targetDdl = ddl.tablePreview(t);
        if (!ddl.isOracle()) {
          // bez CASCADE CONSTRAINTS: najpierw klucze obce usuwanej tabeli (faza przed DROP TABLE), zeby kolejnosc
          // usuwania kilku powiazanych tabel nie miala znaczenia; FK z pozostajacych tabel to osobne roznice
          for (Constraint c : t.constraints) {
            if (c.kind == SchemaModel.FOREIGN && c.name != null) {
              d.add(P_DROP_FK, ddl.dropConstraint(t, c));
            }
          }
        }
        d.add(P_DROP_TABLE, ddl.dropTable(t));
      }
    }
  }

  private void columns(Table s, Table t) {
    for (Column sc : s.columns.values()) {
      Column tc = t.columns.get(sc.name);
      if (tc == null) {
        Difference d = diff("COLUMN", s.name, sc.name, MISSING,
          !sc.nullable && sc.defaultValue == null && sc.identity == null && sc.virtual == null ? "NOT NULL bez DEFAULT - tabela musi byc pusta" : null);
        d.sourceDdl = ddl.columnDef(sc);
        d.add(P_COLUMN, ddl.addColumn(t, sc));
        continue;
      }
      boolean typeDiff = !normalizeSql(sc.type).equals(normalizeSql(tc.type));
      boolean nullDiff = sc.nullable != tc.nullable && sc.virtual == null;
      boolean defaultDiff = !normalizeSql(sc.defaultValue).equals(normalizeSql(tc.defaultValue));
      boolean virtualDiff = !normalizeSql(sc.virtual).equals(normalizeSql(tc.virtual));
      boolean identityDiff = sc.identity == null ? tc.identity != null : !sc.identity.equals(tc.identity);
      if (!typeDiff && !nullDiff && !defaultDiff && !virtualDiff && !identityDiff) {
        continue;
      }
      StringBuilder detail = new StringBuilder();
      if (typeDiff) {
        detail.append("typ: ").append(tc.type).append(" -> ").append(sc.type).append("; ");
      }
      if (nullDiff) {
        detail.append(tc.nullable ? "NULL -> NOT NULL; " : "NOT NULL -> NULL; ");
      }
      if (defaultDiff) {
        detail.append("DEFAULT: ").append(tc.defaultValue).append(" -> ").append(sc.defaultValue).append("; ");
      }
      if (virtualDiff) {
        detail.append("wyrazenie: ").append(tc.virtual).append(" -> ").append(sc.virtual).append("; ");
      }
      if (identityDiff) {
        detail.append("identity: ").append(tc.identity).append(" -> ").append(sc.identity).append("; ");
      }
      Difference d = diff("COLUMN", s.name, sc.name, CHANGED, detail.toString().trim());
      d.sourceDdl = ddl.columnDef(sc);
      d.targetDdl = ddl.columnDef(tc);
      if (virtualDiff || identityDiff) {
        // kolumny wirtualnej / identity nie da sie zwyczajnie zmienic - usuniecie i dodanie traci dane
        d.add(P_COLUMN, "-- " + ddl.dropColumn(t, tc) + "; -- (traci dane)");
        d.add(P_COLUMN, "-- " + ddl.addColumn(t, sc) + ";");
      } else {
        for (String sql : ddl.modifyColumn(t, sc, tc, typeDiff, nullDiff, defaultDiff)) {
          d.add(P_COLUMN, sql);
        }
      }
    }
    for (Column tc : t.columns.values()) {
      if (!s.columns.containsKey(tc.name)) {
        Difference d = diff("COLUMN", t.name, tc.name, EXTRA, "usuniecie kolumny traci dane");
        d.targetDdl = ddl.columnDef(tc);
        d.add(P_DROP_COLUMN, ddl.dropColumn(t, tc));
      }
    }
  }

  private static boolean paired(Constraint a, Constraint b) {
    if (a.kind != b.kind) {
      return false;
    }
    if (a.kind == SchemaModel.PRIMARY) {
      return true;
    }
    if (!a.generatedName && !b.generatedName && a.name != null && a.name.equals(b.name)) {
      return true;
    }
    return a.kind != SchemaModel.CHECK && a.columns.equals(b.columns);
  }

  private void constraints(Table s, Table t) {
    List<Constraint> extra = new ArrayList<Constraint>();
    Map<String, Constraint> targetSig = new LinkedHashMap<String, Constraint>();
    for (Constraint c : t.constraints) {
      targetSig.put(c.signature(), c);
    }
    Map<String, Constraint> sourceSig = new LinkedHashMap<String, Constraint>();
    for (Constraint c : s.constraints) {
      sourceSig.put(c.signature(), c);
    }
    for (Constraint c : t.constraints) {
      if (!sourceSig.containsKey(c.signature())) {
        extra.add(c);
      }
    }
    for (Constraint sc : s.constraints) {
      if (targetSig.containsKey(sc.signature())) {
        continue;
      }
      Constraint pair = null;
      for (Constraint tc : extra) {
        if (paired(sc, tc)) {
          pair = tc;
          break;
        }
      }
      String name = sc.generatedName || sc.name == null ? kindName(sc.kind) : sc.name;
      Difference d;
      if (pair != null) {
        extra.remove(pair);
        d = diff("CONSTRAINT", s.name, name, CHANGED, ddl.constraintDef(pair) + " -> " + ddl.constraintDef(sc));
        d.targetDdl = ddl.addConstraint(t, pair);
        d.add(pair.kind == SchemaModel.FOREIGN ? P_DROP_FK : P_DROP_CONSTRAINT, ddl.dropConstraint(t, pair));
      } else {
        d = diff("CONSTRAINT", s.name, name, MISSING, ddl.constraintDef(sc));
      }
      d.sourceDdl = ddl.addConstraint(s, sc);
      d.add(sc.kind == SchemaModel.FOREIGN ? P_FK : P_CONSTRAINT, ddl.addConstraint(s, sc));
    }
    for (Constraint tc : extra) {
      String name = tc.generatedName || tc.name == null ? kindName(tc.kind) + (tc.name == null ? "" : " " + tc.name) : tc.name;
      Difference d = diff("CONSTRAINT", t.name, name, EXTRA, ddl.constraintDef(tc));
      d.targetDdl = ddl.addConstraint(t, tc);
      d.add(tc.kind == SchemaModel.FOREIGN ? P_DROP_FK : P_DROP_CONSTRAINT, ddl.dropConstraint(t, tc));
    }
  }

  private static String kindName(char kind) {
    switch (kind) {
      case SchemaModel.PRIMARY:
        return "PRIMARY KEY";
      case SchemaModel.UNIQUE:
        return "UNIQUE";
      case SchemaModel.FOREIGN:
        return "FOREIGN KEY";
      default:
        return "CHECK";
    }
  }

  private void indexes(Table s, Table t) {
    Map<String, Index> targetSig = new HashMap<String, Index>();
    for (Index i : t.indexes) {
      targetSig.put(i.signature(), i);
    }
    Map<String, Index> sourceSig = new HashMap<String, Index>();
    for (Index i : s.indexes) {
      sourceSig.put(i.signature(), i);
    }
    List<Index> extra = new ArrayList<Index>();
    for (Index i : t.indexes) {
      if (!sourceSig.containsKey(i.signature())) {
        extra.add(i);
      }
    }
    for (Index si : s.indexes) {
      if (targetSig.containsKey(si.signature())) {
        continue;
      }
      Index pair = null;
      for (Index ti : extra) {
        if (ti.name.equals(si.name) || normalizeSql(ti.columns.toString()).equals(normalizeSql(si.columns.toString()))) {
          pair = ti;
          break;
        }
      }
      Difference d;
      if (pair != null) {
        extra.remove(pair);
        d = diff("INDEX", s.name, si.name, CHANGED, ddl.createIndex(t, pair) + " -> " + ddl.createIndex(s, si));
        d.targetDdl = ddl.createIndex(t, pair);
        d.add(P_DROP_INDEX, ddl.dropIndex(t, pair));
      } else {
        d = diff("INDEX", s.name, si.name, MISSING, null);
      }
      d.sourceDdl = ddl.createIndex(s, si);
      d.add(P_INDEX, ddl.createIndex(s, si));
    }
    for (Index ti : extra) {
      Difference d = diff("INDEX", t.name, ti.name, EXTRA, null);
      d.targetDdl = ddl.createIndex(t, ti);
      d.add(P_DROP_INDEX, ddl.dropIndex(t, ti));
    }
  }

  // ------------------------------------------------------------------ sekwencje

  private void sequences(Schema src, Schema tgt) {
    for (Sequence s : src.sequences.values()) {
      Sequence t = tgt.sequences.get(s.name);
      if (t == null) {
        Difference d = diff("SEQUENCE", null, s.name, MISSING, null);
        d.sourceDdl = ddl.createSequence(s);
        d.add(P_SEQUENCE, ddl.createSequence(s));
      } else if (!s.signature().equals(t.signature())) {
        Difference d = diff("SEQUENCE", null, s.name, CHANGED, null);
        d.sourceDdl = ddl.createSequence(s);
        d.targetDdl = ddl.createSequence(t);
        d.add(P_SEQUENCE, ddl.alterSequence(s));
      }
    }
    for (Sequence t : tgt.sequences.values()) {
      if (!src.sequences.containsKey(t.name)) {
        Difference d = diff("SEQUENCE", null, t.name, EXTRA, null);
        d.targetDdl = ddl.createSequence(t);
        d.add(P_DROP_SEQUENCE, ddl.dropSequence(t));
      }
    }
  }

  // ------------------------------------------------------------------ widoki i kod

  private static final List<String> CODE_ORDER = java.util.Arrays.asList(SchemaLoader.CODE_TYPES);

  private void code(Schema src, Schema tgt) {
    java.util.Set<String> hidden = new java.util.HashSet<String>(src.hiddenCode);
    hidden.addAll(tgt.hiddenCode);
    for (Code s : src.code.values()) {
      if (hidden.contains(s.type)) {
        continue;
      }
      Code t = tgt.code.get(s.type + "/" + s.name);
      boolean view = SchemaModel.VIEW.equals(s.type);
      if (t != null && sameCode(s, t)) {
        continue;
      }
      Difference d = diff(s.type, null, s.name, t == null ? MISSING : CHANGED, null);
      d.sourceDdl = view ? ddl.createView(s) : ddl.createCode(s);
      d.targetDdl = t == null ? null : view ? ddl.createView(t) : ddl.createCode(t);
      if (view) {
        String sql = ddl.createView(s);
        d.add(P_VIEW, sql != null ? sql : "-- " + s.name + ": baza nie podaje tresci widoku");
      } else {
        d.addPlsql(P_CODE + CODE_ORDER.indexOf(s.type), ddl.createCode(s));
      }
    }
    for (Code t : tgt.code.values()) {
      if (!hidden.contains(t.type) && !src.code.containsKey(t.type + "/" + t.name)) {
        boolean view = SchemaModel.VIEW.equals(t.type);
        Difference d = diff(t.type, null, t.name, EXTRA, null);
        d.targetDdl = view ? ddl.createView(t) : ddl.createCode(t);
        // usuwanie: najpierw wyzwalacze i ciala, na koncu specyfikacje
        d.add(view ? P_DROP_VIEW : P_DROP_CODE + (CODE_ORDER.size() - CODE_ORDER.indexOf(t.type)), view ? ddl.dropView(t) : ddl.dropCode(t));
      }
    }
  }

  private static boolean sameCode(Code s, Code t) {
    if (SchemaModel.VIEW.equals(s.type)) {
      return normalizeSql(s.text).equals(normalizeSql(t.text)) && s.columns.equals(t.columns);
    }
    return s.text == null ? t.text == null : s.text.equals(t.text);
  }

  // ------------------------------------------------------------------ skrypt

  /** Skrypt z zaznaczonych roznic, polecenia w kolejnosci faz; header - linie komentarza (bez --) */
  public static String script(List<Difference> diffs, List<String> header) {
    List<Statement> list = new ArrayList<Statement>();
    for (Difference d : diffs) {
      if (d.selected) {
        list.addAll(d.statements);
      }
    }
    // sortowanie stabilne - w fazie kolejnosc roznic
    Collections.sort(list, new Comparator<Statement>() {
      public int compare(Statement a, Statement b) {
        return a.phase < b.phase ? -1 : a.phase == b.phase ? 0 : 1;
      }
    });
    StringBuilder sb = new StringBuilder();
    if (header != null) {
      for (String h : header) {
        for (String line : h.split("\n")) {
          sb.append("-- ").append(line).append('\n');
        }
      }
    }
    int phase = -1;
    for (Statement s : list) {
      if (s.phase != phase) {
        sb.append('\n');
        phase = s.phase;
      }
      if (s.comment()) {
        sb.append(s.sql).append('\n');
      } else if (s.plsql) {
        String code = s.sql;
        while (code.endsWith("\n")) {
          code = code.substring(0, code.length() - 1);
        }
        sb.append(code).append("\n/\n");
      } else {
        sb.append(s.sql).append(";\n");
      }
    }
    return sb.toString();
  }

  // ------------------------------------------------------------------ normalizacja

  /**
   * Tekst SQL do porownania: poza literalami wielkie litery i jedna spacja, bez spacji przy nawiasach,
   * przecinkach i kropkach, bez cudzyslowow przy zwyklych nazwach ("NAZWA" = NAZWA).
   */
  public static String normalizeSql(String s) {
    if (s == null) {
      return "";
    }
    StringBuilder sb = new StringBuilder(s.length());
    int i = 0;
    int n = s.length();
    while (i < n) {
      char ch = s.charAt(i);
      if (ch == '\'') {
        int j = i + 1;
        while (j < n) {
          if (s.charAt(j) == '\'') {
            if (j + 1 < n && s.charAt(j + 1) == '\'') {
              j += 2;
              continue;
            }
            break;
          }
          j++;
        }
        sb.append(s, i, Math.min(n, j + 1));
        i = j + 1;
      } else if (ch == '"') {
        int j = s.indexOf('"', i + 1);
        if (j < 0) {
          j = n - 1;
        }
        String name = s.substring(i + 1, j);
        if (name.matches("[A-Z][A-Z0-9_$#]*")) {
          sb.append(name);
        } else {
          sb.append(s, i, j + 1);
        }
        i = j + 1;
      } else if (Character.isWhitespace(ch)) {
        if (sb.length() > 0 && sb.charAt(sb.length() - 1) != ' ') {
          sb.append(' ');
        }
        i++;
      } else {
        sb.append(Character.toUpperCase(ch));
        i++;
      }
    }
    return sb.toString().trim().replaceAll(" ?([(),.]) ?", "$1");
  }

  /** Kod: konce linii \n, bez spacji na koncach linii i pustych linii na koncu */
  public static String normalizeCode(String s) {
    if (s == null) {
      return null;
    }
    String[] lines = s.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
    StringBuilder sb = new StringBuilder();
    for (String line : lines) {
      int e = line.length();
      while (e > 0 && Character.isWhitespace(line.charAt(e - 1))) {
        e--;
      }
      sb.append(line, 0, e).append('\n');
    }
    int e = sb.length();
    while (e > 0 && Character.isWhitespace(sb.charAt(e - 1))) {
      e--;
    }
    return sb.substring(0, e);
  }

  /**
   * Bez kwalifikatora wlasnego schematu ("OWNER".x, owner.x) - kod i widoki obu schematow porownywalne,
   * a skrypt tworzy obiekty w biezacym schemacie.
   */
  public static String stripOwner(String text, String owner) {
    if (text == null || owner == null || owner.length() == 0) {
      return text;
    }
    Pattern quoted = Pattern.compile("\"" + Pattern.quote(owner) + "\"\\s*\\.\\s*(?=[\"\\w])");
    Pattern plain = owner.matches("[A-Za-z][A-Za-z0-9_$#]*")
      ? Pattern.compile("(?<![\\w$#\".])" + Pattern.quote(owner) + "\\s*\\.\\s*(?=[\"\\w])", Pattern.CASE_INSENSITIVE) : null;
    // tylko poza literalami '...' i komentarzami (-- i /* */)
    StringBuilder sb = new StringBuilder(text.length());
    int i = 0;
    int n = text.length();
    int start = 0;
    while (i < n) {
      char ch = text.charAt(i);
      int end = -1;
      if (ch == '\'') {
        end = i + 1;
        while (end < n) {
          if (text.charAt(end) == '\'') {
            if (end + 1 < n && text.charAt(end + 1) == '\'') {
              end += 2;
              continue;
            }
            break;
          }
          end++;
        }
        end = Math.min(n, end + 1);
      } else if (ch == '-' && i + 1 < n && text.charAt(i + 1) == '-') {
        end = text.indexOf('\n', i);
        end = end < 0 ? n : end;
      } else if (ch == '/' && i + 1 < n && text.charAt(i + 1) == '*') {
        end = text.indexOf("*/", i + 2);
        end = end < 0 ? n : end + 2;
      }
      if (end < 0) {
        i++;
        continue;
      }
      sb.append(stripCode(text.substring(start, i), quoted, plain)).append(text, i, end);
      i = end;
      start = end;
    }
    return sb.append(stripCode(text.substring(start), quoted, plain)).toString();
  }

  private static String stripCode(String code, Pattern quoted, Pattern plain) {
    String t = quoted.matcher(code).replaceAll("");
    return plain == null ? t : plain.matcher(t).replaceAll("");
  }
}

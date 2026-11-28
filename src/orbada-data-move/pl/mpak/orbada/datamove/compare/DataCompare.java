package pl.mpak.orbada.datamove.compare;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ORBADA (I2): porownanie danych - wynik zapytania zrodlowego (np. select * from tabela@dblink where ...)
 * z tabela docelowa w tym samym polaczeniu, dopasowanie wierszy po kluczu, skrypt wyrownujacy
 * (DELETE / UPDATE / INSERT z literalami). Czyste JDBC, bez Swinga - testowalne.
 * <p>Porownywane sa kolumny wystepujace po obu stronach (nazwy bez wzgledu na wielkosc liter).
 * Wiersze zrodla trzymane w pamieci, tabela docelowa czytana strumieniowo.
 */
public class DataCompare {

  public static final int ONLY_SOURCE = 1;
  public static final int ONLY_TARGET = 2;
  public static final int CHANGED = 3;

  /** Kolumna wyniku */
  public static class Column {
    public String name;
    public int type;
    public String typeName;

    boolean isChar() {
      return type == Types.CHAR || type == Types.NCHAR;
    }
  }

  /** Struktura: kolumny zrodla i celu, kolumny wspolne (nazwy z celu), domyslny klucz, cechy bazy */
  public static class Structure {
    public String query;
    public String table;
    public final List<Column> sourceColumns = new ArrayList<Column>();
    public final List<Column> targetColumns = new ArrayList<Column>();
    /** kolumny wspolne - nazwy z tabeli docelowej, w kolejnosci tabeli */
    public final List<String> common = new ArrayList<String>();
    /** kolumny celu, ktorych brak w zrodle (przy INSERT dostana wartosc domyslna) */
    public final List<String> targetOnly = new ArrayList<String>();
    public final List<String> defaultKey = new ArrayList<String>();
    public Dialect dialect;

    Column targetColumn(String name) {
      for (Column c : targetColumns) {
        if (c.name.equalsIgnoreCase(name)) {
          return c;
        }
      }
      return null;
    }
  }

  public static class Options {
    /** kolumny klucza (nazwy z listy common) */
    public List<String> key = new ArrayList<String>();
    /** warunek WHERE dla tabeli docelowej (bez slowa WHERE), pusty - cala tabela */
    public String targetWhere;
  }

  /** Roznica: wartosci kolumn wspolnych (kolejnosc Structure.common) */
  public static class Diff {
    public int kind;
    public Object[] source;
    public Object[] target;
    /** indeksy kolumn roznych (CHANGED) */
    public int[] changed;
  }

  public static class Result {
    public final List<Diff> diffs = new ArrayList<Diff>();
    public List<String> columns;
    public int[] keyIndex;
    public long sourceRows;
    public long targetRows;
    public long same;
    public int onlySource;
    public int onlyTarget;
    public int changed;
    public int sourceDuplicates;
    public int targetDuplicates;
  }

  /** Cechy bazy potrzebne do literalow i identyfikatorow */
  public static class Dialect {
    public String product = "";
    public String quote = "\"";
    public boolean upper = true;
    public boolean lower;

    boolean is(String name) {
      return product.toLowerCase(Locale.ROOT).contains(name);
    }

    public static Dialect of(Connection conn) throws SQLException {
      Dialect d = new Dialect();
      DatabaseMetaData md = conn.getMetaData();
      d.product = md.getDatabaseProductName() == null ? "" : md.getDatabaseProductName();
      try {
        String q = md.getIdentifierQuoteString();
        d.quote = q == null || q.trim().length() == 0 ? "" : q.trim();
        d.upper = md.storesUpperCaseIdentifiers();
        d.lower = md.storesLowerCaseIdentifiers();
      } catch (SQLException ex) {
        // zostaja domyslne
      }
      return d;
    }
  }

  private volatile boolean cancelled;
  private volatile Statement current;

  /** Przerywa porownanie (z innego watku) */
  public void cancel() {
    cancelled = true;
    Statement st = current;
    if (st != null) {
      try {
        st.cancel();
      } catch (Throwable ex) {
        // ignorowane
      }
    }
  }

  // ---------------------------------------------------------------- zapytanie i tabela

  private static final Pattern FIRST_WORD = Pattern.compile("^[\\s(]*(?:(?:--[^\\n]*\\n|/\\*.*?\\*/)[\\s(]*)*(\\w+)", Pattern.DOTALL);
  private static final String IDENT = "(?:\"[^\"]+\"|`[^`]+`|[\\w$#]+)";
  private static final Pattern FROM_KEYWORD = Pattern.compile("\\bfrom\\s+", Pattern.CASE_INSENSITIVE);
  private static final Pattern FROM =Pattern.compile("\\bfrom\\s+(" + IDENT + "(?:\\s*\\.\\s*" + IDENT + ")*)", Pattern.CASE_INSENSITIVE);

  /** Czy tekst jest zapytaniem (SELECT / WITH) - tylko takie wolno wykonac jako zrodlo */
  public static boolean isQuery(String sql) {
    if (sql == null) {
      return false;
    }
    Matcher m = FIRST_WORD.matcher(sql);
    if (!m.find()) {
      return false;
    }
    String w = m.group(1).toLowerCase(Locale.ROOT);
    return w.equals("select") || w.equals("with");
  }

  /** Bez koncowego ; i linii z / */
  public static String cleanQuery(String sql) {
    String s = sql == null ? "" : sql.trim();
    boolean again = true;
    while (again) {
      again = false;
      if (s.endsWith(";")) {
        s = s.substring(0, s.length() - 1).trim();
        again = true;
      }
      if (s.endsWith("\n/") || s.equals("/")) {
        s = s.substring(0, s.length() - 1).trim();
        again = true;
      }
    }
    return s;
  }

  /** Tabela z pierwszej frazy FROM zapytania (bez @dblink) albo null */
  public static String guessTable(String query) {
    String q = stripComments(query == null ? "" : query);
    Matcher kw = FROM_KEYWORD.matcher(q);
    if (!kw.find() || q.startsWith("(", kw.end())) {
      // pierwsze FROM z podzapytaniem - tabeli nie zgadujemy
      return null;
    }
    Matcher m = FROM.matcher(q);
    if (!m.find(kw.start())) {
      return null;
    }
    return m.group(1).replaceAll("\\s*\\.\\s*", ".");
  }

  private static String stripComments(String sql) {
    return sql.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("--[^\\n]*", " ");
  }

  // ---------------------------------------------------------------- struktura

  /** Kolumny zrodla i celu, kolumny wspolne, domyslny klucz (PK celu, a bez niego indeks unikalny) */
  public static Structure load(Connection conn, String query, String table) throws SQLException {
    Structure s = new Structure();
    s.query = cleanQuery(query);
    s.table = table == null ? "" : table.trim();
    if (s.table.length() == 0) {
      throw new SQLException("Target table not specified");
    }
    s.dialect = Dialect.of(conn);
    readColumns(conn, "select * from (\n" + s.query + "\n) q_ where 1 = 0", s.query, s.sourceColumns);
    readColumns(conn, "select * from " + s.table + " where 1 = 0", null, s.targetColumns);
    for (Column t : s.targetColumns) {
      if (findColumn(s.sourceColumns, t.name) >= 0) {
        s.common.add(t.name);
      } else {
        s.targetOnly.add(t.name);
      }
    }
    List<String> key = primaryKey(conn, s.table);
    List<String> fixed = new ArrayList<String>();
    for (String k : key) {
      int i = indexOfIgnoreCase(s.common, k);
      if (i < 0) {
        fixed.clear();
        break;
      }
      fixed.add(s.common.get(i));
    }
    s.defaultKey.addAll(fixed);
    return s;
  }

  private static void readColumns(Connection conn, String sql, String fallback, List<Column> list) throws SQLException {
    Statement st = conn.createStatement();
    try {
      ResultSet rs;
      try {
        rs = st.executeQuery(sql);
      } catch (SQLException ex) {
        if (fallback == null) {
          throw ex;
        }
        // np. baza bez podzapytan w FROM z WITH - opis bez wykonania
        java.sql.PreparedStatement ps = conn.prepareStatement(fallback);
        try {
          ResultSetMetaData md = ps.getMetaData();
          if (md == null) {
            throw ex;
          }
          addColumns(md, list);
        } finally {
          ps.close();
        }
        return;
      }
      try {
        addColumns(rs.getMetaData(), list);
      } finally {
        rs.close();
      }
    } finally {
      st.close();
    }
  }

  private static void addColumns(ResultSetMetaData md, List<Column> list) throws SQLException {
    for (int i = 1; i <= md.getColumnCount(); i++) {
      Column c = new Column();
      c.name = md.getColumnLabel(i);
      if (c.name == null || c.name.length() == 0) {
        c.name = md.getColumnName(i);
      }
      c.type = md.getColumnType(i);
      c.typeName = md.getColumnTypeName(i);
      list.add(c);
    }
  }

  static int findColumn(List<Column> list, String name) {
    for (int i = 0; i < list.size(); i++) {
      if (list.get(i).name.equalsIgnoreCase(name)) {
        return i;
      }
    }
    return -1;
  }

  static int indexOfIgnoreCase(List<String> list, String name) {
    for (int i = 0; i < list.size(); i++) {
      if (list.get(i).equalsIgnoreCase(name)) {
        return i;
      }
    }
    return -1;
  }

  /** Czesci nazwy schemat.tabela (cudzyslowy zdjete, w [1] true gdy czesc byla w cudzyslowie) */
  static List<String[]> nameParts(String name) {
    List<String[]> parts = new ArrayList<String[]>();
    StringBuilder sb = new StringBuilder();
    boolean quoted = false;
    boolean wasQuoted = false;
    char qc = 0;
    for (int i = 0; i < name.length(); i++) {
      char ch = name.charAt(i);
      if (quoted) {
        if (ch == qc) {
          quoted = false;
        } else {
          sb.append(ch);
        }
      } else if (ch == '"' || ch == '`' || ch == '[') {
        quoted = true;
        wasQuoted = true;
        qc = ch == '[' ? ']' : ch;
      } else if (ch == '.') {
        parts.add(new String[] {sb.toString(), String.valueOf(wasQuoted)});
        sb.setLength(0);
        wasQuoted = false;
      } else if (!Character.isWhitespace(ch)) {
        sb.append(ch);
      }
    }
    parts.add(new String[] {sb.toString(), String.valueOf(wasQuoted)});
    return parts;
  }

  private static List<String> variants(String[] part) {
    List<String> v = new ArrayList<String>();
    v.add(part[0]);
    if (!Boolean.valueOf(part[1])) {
      String u = part[0].toUpperCase(Locale.ROOT);
      String l = part[0].toLowerCase(Locale.ROOT);
      if (!v.contains(u)) {
        v.add(u);
      }
      if (!v.contains(l)) {
        v.add(l);
      }
    }
    return v;
  }

  /** Klucz glowny tabeli (metadane JDBC), bez niego pierwszy indeks unikalny; pusta lista gdy brak */
  static List<String> primaryKey(Connection conn, String table) {
    try {
      DatabaseMetaData md = conn.getMetaData();
      List<String[]> parts = nameParts(table);
      String[] tablePart = parts.get(parts.size() - 1);
      List<String[]> places = new ArrayList<String[]>(); // {catalog, schema}
      if (parts.size() >= 2) {
        for (String sch : variants(parts.get(parts.size() - 2))) {
          places.add(new String[] {null, sch});
          places.add(new String[] {sch, null});
        }
      } else {
        String schema = null;
        try {
          schema = conn.getSchema();
        } catch (Throwable ex) {
          // stary sterownik
        }
        String catalog = null;
        try {
          catalog = conn.getCatalog();
        } catch (Throwable ex) {
          // brak
        }
        if (schema == null && md.getUserName() != null && md.storesUpperCaseIdentifiers()) {
          schema = md.getUserName().toUpperCase(Locale.ROOT);
        }
        if (schema != null) {
          places.add(new String[] {null, schema});
        }
        if (catalog != null && catalog.length() > 0) {
          places.add(new String[] {catalog, null});
        }
        places.add(new String[] {null, null});
      }
      for (int pass = 0; pass < 2; pass++) {
        for (String[] place : places) {
          for (String t : variants(tablePart)) {
            List<String> key = pass == 0 ? pkColumns(md, place[0], place[1], t) : uniqueColumns(md, place[0], place[1], t);
            if (!key.isEmpty()) {
              return key;
            }
          }
        }
      }
    } catch (Throwable ex) {
      // bez klucza domyslnego - uzytkownik wybierze
    }
    return new ArrayList<String>();
  }

  private static List<String> pkColumns(DatabaseMetaData md, String catalog, String schema, String table) throws SQLException {
    TreeMap<Integer, String> cols = new TreeMap<Integer, String>();
    Set<String> owners = new HashSet<String>();
    ResultSet rs = md.getPrimaryKeys(catalog, schema, table);
    try {
      while (rs.next()) {
        cols.put(rs.getInt("KEY_SEQ"), rs.getString("COLUMN_NAME"));
        owners.add(rs.getString("TABLE_CAT") + "." + rs.getString("TABLE_SCHEM"));
      }
    } finally {
      rs.close();
    }
    // bez schematu tabela o tej nazwie moze byc w kilku schematach - wtedy nie zgadujemy
    return owners.size() == 1 ? new ArrayList<String>(cols.values()) : new ArrayList<String>();
  }

  private static List<String> uniqueColumns(DatabaseMetaData md, String catalog, String schema, String table) throws SQLException {
    Map<String, TreeMap<Integer, String>> indexes = new LinkedHashMap<String, TreeMap<Integer, String>>();
    Set<String> owners = new HashSet<String>();
    ResultSet rs = md.getIndexInfo(catalog, schema, table, true, true);
    try {
      while (rs.next()) {
        String index = rs.getString("INDEX_NAME");
        String column = rs.getString("COLUMN_NAME");
        if (index == null || column == null || rs.getBoolean("NON_UNIQUE")) {
          continue;
        }
        owners.add(rs.getString("TABLE_CAT") + "." + rs.getString("TABLE_SCHEM"));
        TreeMap<Integer, String> cols = indexes.get(index);
        if (cols == null) {
          cols = new TreeMap<Integer, String>();
          indexes.put(index, cols);
        }
        cols.put(rs.getInt("ORDINAL_POSITION"), column);
      }
    } finally {
      rs.close();
    }
    if (owners.size() != 1 || indexes.isEmpty()) {
      return new ArrayList<String>();
    }
    TreeMap<Integer, String> best = null;
    for (Map.Entry<String, TreeMap<Integer, String>> e : indexes.entrySet()) {
      if (best == null || e.getValue().size() < best.size()) {
        best = e.getValue();
      }
    }
    return best == null ? new ArrayList<String>() : new ArrayList<String>(best.values());
  }

  // ---------------------------------------------------------------- porownanie

  /**
   * Porownanie. Instancja jednorazowa: po cancel() kolejne wywolanie tez konczy sie "Cancelled"
   * (cancel moze przyjsc z innego watku jeszcze przed startem - zerowanie flagi zgubiloby je).
   */
  public Result compare(Connection conn, Structure s, Options o) throws SQLException {
    if (o.key == null || o.key.isEmpty()) {
      throw new SQLException("No key columns");
    }
    Result r = new Result();
    r.columns = new ArrayList<String>(s.common);
    int n = r.columns.size();
    r.keyIndex = new int[o.key.size()];
    for (int i = 0; i < r.keyIndex.length; i++) {
      r.keyIndex[i] = indexOfIgnoreCase(r.columns, o.key.get(i));
      if (r.keyIndex[i] < 0) {
        throw new SQLException("Key column not found: " + o.key.get(i));
      }
    }
    boolean[] charCol = new boolean[n];
    for (int c = 0; c < n; c++) {
      Column t = s.targetColumn(r.columns.get(c));
      charCol[c] = t != null && t.isChar();
    }

    // zrodlo do pamieci
    Map<String, Object[]> source = new LinkedHashMap<String, Object[]>();
    Statement st = conn.createStatement();
    current = st;
    try {
      ResultSet rs = st.executeQuery(s.query);
      try {
        int[] map = columnMap(rs.getMetaData(), r.columns);
        int[] types = types(rs.getMetaData(), map);
        while (rs.next()) {
          checkCancel();
          Object[] row = readRow(rs, map, types, charCol);
          r.sourceRows++;
          String k = keyText(row, r.keyIndex);
          if (source.containsKey(k)) {
            r.sourceDuplicates++;
          } else {
            source.put(k, row);
          }
        }
      } finally {
        rs.close();
      }
    } finally {
      current = null;
      st.close();
    }

    // cel strumieniowo
    String where = o.targetWhere == null ? "" : o.targetWhere.trim();
    if (where.toLowerCase(Locale.ROOT).startsWith("where ")) {
      where = where.substring(6).trim();
    }
    String sql = "select * from " + s.table + (where.length() > 0 ? " where " + where : "");
    Set<String> seen = new HashSet<String>();
    st = conn.createStatement();
    current = st;
    try {
      ResultSet rs = st.executeQuery(sql);
      try {
        int[] map = columnMap(rs.getMetaData(), r.columns);
        int[] types = types(rs.getMetaData(), map);
        while (rs.next()) {
          checkCancel();
          Object[] row = readRow(rs, map, types, charCol);
          r.targetRows++;
          String k = keyText(row, r.keyIndex);
          if (!seen.add(k)) {
            // drugi wiersz celu z tym samym kluczem - nie generujemy dla niego polecen (UPDATE/DELETE po kluczu
            // objelyby oba)
            r.targetDuplicates++;
            continue;
          }
          Object[] src = source.remove(k);
          if (src == null) {
            Diff d = new Diff();
            d.kind = ONLY_TARGET;
            d.target = row;
            r.diffs.add(d);
            r.onlyTarget++;
            continue;
          }
          int[] changed = changedColumns(src, row);
          if (changed.length == 0) {
            r.same++;
          } else {
            Diff d = new Diff();
            d.kind = CHANGED;
            d.source = src;
            d.target = row;
            d.changed = changed;
            r.diffs.add(d);
            r.changed++;
          }
        }
      } finally {
        rs.close();
      }
    } finally {
      current = null;
      st.close();
    }
    for (Iterator<Object[]> i = source.values().iterator(); i.hasNext(); ) {
      Diff d = new Diff();
      d.kind = ONLY_SOURCE;
      d.source = i.next();
      r.diffs.add(d);
      r.onlySource++;
    }
    return r;
  }

  private void checkCancel() throws SQLException {
    if (cancelled) {
      throw new SQLException("Cancelled");
    }
  }

  /** map[c] = indeks kolumny wyniku (1..) dla kolumny wspolnej c */
  private static int[] columnMap(ResultSetMetaData md, List<String> columns) throws SQLException {
    int[] map = new int[columns.size()];
    for (int c = 0; c < map.length; c++) {
      for (int i = 1; i <= md.getColumnCount(); i++) {
        String name = md.getColumnLabel(i);
        if (name == null || name.length() == 0) {
          name = md.getColumnName(i);
        }
        if (columns.get(c).equalsIgnoreCase(name)) {
          map[c] = i;
          break;
        }
      }
      if (map[c] == 0) {
        throw new SQLException("Column not found: " + columns.get(c));
      }
    }
    return map;
  }

  private static int[] types(ResultSetMetaData md, int[] map) throws SQLException {
    int[] t = new int[map.length];
    for (int c = 0; c < map.length; c++) {
      t[c] = md.getColumnType(map[c]);
    }
    return t;
  }

  private static Object[] readRow(ResultSet rs, int[] map, int[] types, boolean[] charCol) throws SQLException {
    Object[] row = new Object[map.length];
    for (int c = 0; c < map.length; c++) {
      Object v = read(rs, map[c], types[c]);
      if (v instanceof String && (charCol[c] || types[c] == Types.CHAR || types[c] == Types.NCHAR)) {
        v = rtrim((String) v);
      }
      row[c] = v;
    }
    return row;
  }

  /**
   * Wartosc kolumny: liczby jako BigDecimal, daty i znaczniki czasu jako Timestamp (Oracle DATE ma czas),
   * czas jako Time, binarne jako byte[], logiczne jako Boolean, reszta jako tekst.
   */
  static Object read(ResultSet rs, int i, int type) throws SQLException {
    Object v;
    switch (type) {
      case Types.NUMERIC:
      case Types.DECIMAL:
      case Types.INTEGER:
      case Types.SMALLINT:
      case Types.TINYINT:
      case Types.BIGINT:
      case Types.REAL:
      case Types.FLOAT:
      case Types.DOUBLE:
        try {
          v = rs.getBigDecimal(i);
        } catch (Exception ex) {
          v = number(rs.getObject(i));
        }
        break;
      case Types.DATE:
      case Types.TIMESTAMP:
        try {
          v = rs.getTimestamp(i);
        } catch (Exception ex) {
          v = rs.getString(i);
        }
        break;
      case Types.TIME:
        try {
          v = rs.getTime(i);
        } catch (Exception ex) {
          v = rs.getString(i);
        }
        break;
      case Types.BINARY:
      case Types.VARBINARY:
      case Types.LONGVARBINARY:
      case Types.BLOB:
        v = rs.getBytes(i);
        break;
      case Types.BIT:
      case Types.BOOLEAN:
        v = rs.getObject(i);
        if (v instanceof Number) {
          v = number(v);
        } else if (v != null && !(v instanceof Boolean)) {
          v = v.toString();
        }
        break;
      default:
        v = rs.getString(i);
        if (v == null) {
          return null;
        }
        // np. Oracle BINARY_DOUBLE - liczba pod niestandardowym typem
        if (type == 100 || type == 101) {
          v = number(v);
        }
    }
    return rs.wasNull() ? null : v;
  }

  private static Object number(Object o) {
    if (o == null) {
      return null;
    }
    if (o instanceof BigDecimal) {
      return o;
    }
    try {
      return new BigDecimal(o.toString());
    } catch (NumberFormatException ex) {
      return o.toString(); // NaN, Infinity
    }
  }

  private static String rtrim(String s) {
    int n = s.length();
    while (n > 0 && s.charAt(n - 1) == ' ') {
      n--;
    }
    return s.substring(0, n);
  }

  /** Indeksy kolumn o roznych wartosciach */
  static int[] changedColumns(Object[] a, Object[] b) {
    int count = 0;
    int[] tmp = new int[a.length];
    for (int c = 0; c < a.length; c++) {
      if (!same(a[c], b[c])) {
        tmp[count++] = c;
      }
    }
    return Arrays.copyOf(tmp, count);
  }

  /** Rownosc wartosci: liczby wg wartosci (1.0 = 1), binarne bajt po bajcie, reszta po tekscie kanonicznym */
  static boolean same(Object a, Object b) {
    if (a == null || b == null) {
      return a == b;
    }
    if (a instanceof BigDecimal && b instanceof BigDecimal) {
      return ((BigDecimal) a).compareTo((BigDecimal) b) == 0;
    }
    if (a instanceof byte[] && b instanceof byte[]) {
      return Arrays.equals((byte[]) a, (byte[]) b);
    }
    return canonical(a).equals(canonical(b));
  }

  /** Tekst kanoniczny wartosci - do kluczy mapy i porownania wartosci roznych typow */
  static String canonical(Object v) {
    if (v == null) {
      return String.valueOf((char) 0);
    }
    if (v instanceof BigDecimal) {
      BigDecimal d = (BigDecimal) v;
      return d.signum() == 0 ? "0" : d.stripTrailingZeros().toPlainString();
    }
    if (v instanceof byte[]) {
      return hex((byte[]) v);
    }
    if (v instanceof Timestamp) {
      return timestampText((Timestamp) v);
    }
    return v.toString();
  }

  static String keyText(Object[] row, int[] keyIndex) {
    StringBuilder sb = new StringBuilder();
    for (int i : keyIndex) {
      String t = row[i] == null ? "N" : "V" + canonical(row[i]);
      sb.append(t.length()).append(':').append(t);
    }
    return sb.toString();
  }

  // ---------------------------------------------------------------- skrypt

  /**
   * Skrypt wyrownujacy cel do zrodla: DELETE (wiersze tylko w celu), UPDATE (rozne kolumny), INSERT (tylko w zrodle).
   * header - linie komentarza na poczatku (bez --).
   */
  public static String script(Structure s, Result r, boolean insert, boolean update, boolean delete, List<String> header) {
    StringBuilder sb = new StringBuilder();
    if (header != null) {
      for (String h : header) {
        for (String line : h.split("\n")) {
          sb.append("-- ").append(line).append('\n');
        }
      }
      sb.append('\n');
    }
    Dialect d = s.dialect;
    int n = r.columns.size();
    String[] ident = new String[n];
    Column[] cols = new Column[n];
    for (int c = 0; c < n; c++) {
      ident[c] = identifier(d, r.columns.get(c));
      cols[c] = s.targetColumn(r.columns.get(c));
    }
    if (delete) {
      for (Diff diff : r.diffs) {
        if (diff.kind == ONLY_TARGET) {
          sb.append("DELETE FROM ").append(s.table).append(" WHERE ");
          where(sb, d, r, ident, cols, diff.target);
          sb.append(";\n");
        }
      }
    }
    if (update) {
      for (Diff diff : r.diffs) {
        if (diff.kind == CHANGED) {
          sb.append("UPDATE ").append(s.table).append(" SET ");
          for (int i = 0; i < diff.changed.length; i++) {
            int c = diff.changed[i];
            if (i > 0) {
              sb.append(", ");
            }
            sb.append(ident[c]).append(" = ").append(literal(d, cols[c], diff.source[c]));
          }
          sb.append(" WHERE ");
          where(sb, d, r, ident, cols, diff.target);
          sb.append(";\n");
        }
      }
    }
    if (insert) {
      for (Diff diff : r.diffs) {
        if (diff.kind == ONLY_SOURCE) {
          sb.append("INSERT INTO ").append(s.table).append(" (");
          for (int c = 0; c < n; c++) {
            sb.append(c > 0 ? ", " : "").append(ident[c]);
          }
          sb.append(") VALUES (");
          for (int c = 0; c < n; c++) {
            sb.append(c > 0 ? ", " : "").append(literal(d, cols[c], diff.source[c]));
          }
          sb.append(");\n");
        }
      }
    }
    return sb.toString();
  }

  private static void where(StringBuilder sb, Dialect d, Result r, String[] ident, Column[] cols, Object[] row) {
    for (int i = 0; i < r.keyIndex.length; i++) {
      int c = r.keyIndex[i];
      if (i > 0) {
        sb.append(" AND ");
      }
      sb.append(ident[c]);
      if (row[c] == null) {
        sb.append(" IS NULL");
      } else {
        sb.append(" = ").append(literal(d, cols[c], row[c]));
      }
    }
  }

  private static final Pattern PLAIN_ID = Pattern.compile("[A-Za-z_][A-Za-z0-9_$#]*");

  /** Nazwa kolumny - w cudzyslowie, gdy nie jest zwyklym identyfikatorem w wielkosci liter bazy */
  public static String identifier(Dialect d, String name) {
    boolean plain = PLAIN_ID.matcher(name).matches()
      && !(d.upper && !name.equals(name.toUpperCase(Locale.ROOT)))
      && !(d.lower && !name.equals(name.toLowerCase(Locale.ROOT)));
    if (plain || d.quote.length() == 0) {
      return name;
    }
    String close = d.quote.equals("[") ? "]" : d.quote;
    return d.quote + name.replace(close, close + close) + close;
  }

  /** Literal SQL wartosci dla danej bazy */
  public static String literal(Dialect d, Column column, Object v) {
    if (v == null) {
      return "NULL";
    }
    if (v instanceof BigDecimal) {
      return canonical(v);
    }
    if (v instanceof Boolean) {
      return ((Boolean) v).booleanValue() ? "TRUE" : "FALSE";
    }
    if (v instanceof Timestamp) {
      Timestamp t = (Timestamp) v;
      boolean dateOnly = column != null && column.type == Types.DATE && midnight(t);
      String text = dateOnly ? new SimpleDateFormat("yyyy-MM-dd").format(t) : timestampText(t);
      return typed(d, dateOnly ? "DATE" : "TIMESTAMP", text);
    }
    if (v instanceof Time) {
      return typed(d, "TIME", new SimpleDateFormat("HH:mm:ss").format((Time) v));
    }
    if (v instanceof byte[]) {
      String h = hex((byte[]) v);
      if (d.is("oracle")) {
        return "HEXTORAW('" + h + "')";
      }
      if (d.is("postgres")) {
        return "decode('" + h + "', 'hex')";
      }
      if (d.is("microsoft")) {
        return "0x" + h;
      }
      return "X'" + h + "'";
    }
    String text = v.toString();
    if (d.is("oracle") && column != null && isFloat(column.type)) {
      // NaN / nieskonczonosc z BINARY_DOUBLE / BINARY_FLOAT (read() zwraca je jako tekst; BINARY_FLOAT to typ 100)
      String prefix = column.type == 100 || "BINARY_FLOAT".equalsIgnoreCase(column.typeName) ? "BINARY_FLOAT_" : "BINARY_DOUBLE_";
      if (text.equals("NaN")) {
        return prefix + "NAN";
      }
      if (text.equals("Infinity")) {
        return prefix + "INFINITY";
      }
      if (text.equals("-Infinity")) {
        return "-" + prefix + "INFINITY";
      }
    }
    return string(d, text);
  }

  private static boolean isFloat(int type) {
    return type == Types.FLOAT || type == Types.DOUBLE || type == Types.REAL || type == 100 || type == 101;
  }

  private static String typed(Dialect d, String type, String text) {
    if (d.is("derby")) {
      return type + "('" + text + "')";
    }
    if (d.is("sqlite") || d.is("microsoft")) {
      return "'" + text + "'";
    }
    return type + " '" + text + "'";
  }

  /** Literal tekstowy; w Oracle dlugie teksty dzielone na to_clob(...) || ... (literal ma limit 4000 bajtow) */
  static String string(Dialect d, String s) {
    boolean mysql = d.is("mysql") || d.is("mariadb");
    if (d.is("oracle") && s.length() > 1000) {
      StringBuilder sb = new StringBuilder();
      int i = 0;
      while (i < s.length()) {
        int end = Math.min(s.length(), i + 1000);
        // nie rozcinamy pary surogatow
        if (end < s.length() && Character.isHighSurrogate(s.charAt(end - 1))) {
          end--;
        }
        sb.append(i > 0 ? " || " : "").append("to_clob(").append(quoteText(s.substring(i, end), false)).append(')');
        i = end;
      }
      return sb.toString();
    }
    return quoteText(s, mysql);
  }

  private static String quoteText(String s, boolean backslash) {
    StringBuilder sb = new StringBuilder(s.length() + 2);
    sb.append('\'');
    for (int i = 0; i < s.length(); i++) {
      char ch = s.charAt(i);
      if (ch == '\'') {
        sb.append("''");
      } else if (ch == '\\' && backslash) {
        sb.append("\\\\");
      } else {
        sb.append(ch);
      }
    }
    return sb.append('\'').toString();
  }

  private static boolean midnight(Timestamp t) {
    Calendar c = Calendar.getInstance();
    c.setTime(t);
    return c.get(Calendar.HOUR_OF_DAY) == 0 && c.get(Calendar.MINUTE) == 0 && c.get(Calendar.SECOND) == 0
      && t.getNanos() == 0;
  }

  /** yyyy-MM-dd HH:mm:ss[.fffffffff] bez zer na koncu ulamka */
  static String timestampText(Timestamp t) {
    String s = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(t);
    int nanos = t.getNanos();
    if (nanos == 0) {
      return s;
    }
    String f = String.valueOf(1000000000 + nanos).substring(1);
    int n = f.length();
    while (n > 0 && f.charAt(n - 1) == '0') {
      n--;
    }
    return s + "." + f.substring(0, n);
  }

  static String hex(byte[] b) {
    char[] digits = "0123456789ABCDEF".toCharArray();
    StringBuilder sb = new StringBuilder(b.length * 2);
    for (byte x : b) {
      sb.append(digits[(x >> 4) & 15]).append(digits[x & 15]);
    }
    return sb.toString();
  }

  /** Krotki tekst wartosci do listy roznic */
  public static String display(Object v, int max) {
    if (v == null) {
      return "NULL";
    }
    String s = v instanceof byte[] ? "0x" + hex((byte[]) v) : canonical(v);
    s = s.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ');
    return s.length() > max ? s.substring(0, max) + "..." : s;
  }

  /** Klucz wiersza do listy roznic: k1=v1, k2=v2 */
  public static String keyDisplay(Result r, Object[] row) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < r.keyIndex.length; i++) {
      int c = r.keyIndex[i];
      sb.append(i > 0 ? ", " : "").append(r.columns.get(c)).append('=').append(display(row[c], 60));
    }
    return sb.toString();
  }

  /** Opis roznic wiersza CHANGED: kol: cel -> zrodlo; ... */
  public static String changeDisplay(Result r, Diff d) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < d.changed.length; i++) {
      int c = d.changed[i];
      sb.append(i > 0 ? "; " : "").append(r.columns.get(c)).append(": ")
        .append(display(d.target[c], 60)).append(" -> ").append(display(d.source[c], 60));
    }
    return sb.toString();
  }

}

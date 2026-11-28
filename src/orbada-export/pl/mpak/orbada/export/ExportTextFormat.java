package pl.mpak.orbada.export;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.HashSet;
import java.util.Set;

/**
 * Formatowanie wyniku zapytania jako JSON albo tabela Markdown (I29).
 * Bez zaleznosci od Swinga, zeby dalo sie testowac.
 *
 * Wartosci: null, Number (liczba JSON / wyrownanie do prawej w Markdown), Boolean, pozostale jako tekst.
 */
public final class ExportTextFormat {

  /** Dostep do danych - JTable albo dane testowe. */
  public interface Rows {
    int getRowCount();
    int getColumnCount();
    String getColumnName(int column);
    /** null, Number, Boolean albo String */
    Object getValue(int row, int column);
  }

  private ExportTextFormat() {
  }

  /**
   * JSON: tablica obiektow, klucze = nazwy kolumn (powtorzone nazwy dostaja przyrostek _2, _3...).
   * pretty=false - jeden obiekt w linii, pretty=true - kazdy klucz w osobnej linii.
   */
  public static void writeJson(Appendable out, Rows rows, boolean pretty) throws IOException {
    String[] keys = uniqueNames(rows);
    int cols = keys.length;
    out.append('[');
    for (int r = 0; r < rows.getRowCount(); r++) {
      out.append(r == 0 ? "\n  {" : ",\n  {");
      for (int c = 0; c < cols; c++) {
        if (c > 0) {
          out.append(',');
        }
        out.append(pretty ? "\n    " : (c > 0 ? " " : ""));
        jsonString(out, keys[c]);
        out.append(": ");
        jsonValue(out, rows.getValue(r, c));
      }
      out.append(pretty && cols > 0 ? "\n  }" : "}");
    }
    out.append(rows.getRowCount() > 0 ? "\n]\n" : "]\n");
  }

  static String[] uniqueNames(Rows rows) {
    int cols = rows.getColumnCount();
    String[] keys = new String[cols];
    Set<String> used = new HashSet<String>();
    for (int c = 0; c < cols; c++) {
      String name = rows.getColumnName(c);
      if (name == null || name.trim().length() == 0) {
        name = "COLUMN" + (c + 1);
      }
      String key = name;
      for (int n = 2; used.contains(key); n++) {
        key = name + "_" + n;
      }
      used.add(key);
      keys[c] = key;
    }
    return keys;
  }

  static void jsonValue(Appendable out, Object value) throws IOException {
    if (value == null) {
      out.append("null");
    }
    else if (value instanceof Boolean) {
      out.append(value.toString());
    }
    else if (value instanceof Number) {
      String n = numberText((Number) value);
      if (n == null) {
        // NaN, Infinity - JSON ich nie zna
        jsonString(out, value.toString());
      }
      else {
        out.append(n);
      }
    }
    else {
      jsonString(out, value.toString());
    }
  }

  /** Liczba bez notacji wykladniczej; null dla NaN/Infinity. */
  static String numberText(Number n) {
    if (n instanceof BigDecimal) {
      return ((BigDecimal) n).toPlainString();
    }
    if (n instanceof BigInteger || n instanceof Long || n instanceof Integer || n instanceof Short || n instanceof Byte) {
      return n.toString();
    }
    double d = n.doubleValue();
    if (Double.isNaN(d) || Double.isInfinite(d)) {
      return null;
    }
    BigDecimal bd = new BigDecimal(n.toString());
    if (bd.signum() == 0) {
      return "0";
    }
    bd = bd.stripTrailingZeros();
    return bd.scale() < 0 ? bd.setScale(0).toPlainString() : bd.toPlainString();
  }

  static void jsonString(Appendable out, String s) throws IOException {
    out.append('"');
    for (int i = 0; i < s.length(); i++) {
      char ch = s.charAt(i);
      switch (ch) {
        case '"': out.append("\\\""); break;
        case '\\': out.append("\\\\"); break;
        case '\n': out.append("\\n"); break;
        case '\r': out.append("\\r"); break;
        case '\t': out.append("\\t"); break;
        case '\b': out.append("\\b"); break;
        case '\f': out.append("\\f"); break;
        default:
          if (ch < 0x20 || ch == 0x2028 || ch == 0x2029) {
            out.append(String.format("\\u%04x", (int) ch));
          }
          else {
            out.append(ch);
          }
      }
    }
    out.append('"');
  }

  /**
   * Tabela Markdown (GFM). Kolumny liczbowe wyrownane do prawej, kolumny dopelnione spacjami.
   * nullText - tekst dla NULL (moze byc pusty).
   */
  public static void writeMarkdown(Appendable out, Rows rows, String nullText) throws IOException {
    int cols = rows.getColumnCount();
    if (cols == 0) {
      return;
    }
    int rowCount = rows.getRowCount();
    String[][] cells = new String[rowCount][cols];
    String[] head = new String[cols];
    boolean[] numeric = new boolean[cols];
    int[] width = new int[cols];
    for (int c = 0; c < cols; c++) {
      head[c] = markdownCell(rows.getColumnName(c));
      width[c] = Math.max(3, head[c].length());
      numeric[c] = true;
    }
    boolean[] anyValue = new boolean[cols];
    for (int r = 0; r < rowCount; r++) {
      for (int c = 0; c < cols; c++) {
        Object v = rows.getValue(r, c);
        String text;
        if (v == null) {
          text = nullText == null ? "" : nullText;
        }
        else if (v instanceof Number) {
          String n = numberText((Number) v);
          text = n == null ? v.toString() : n;
          anyValue[c] = true;
        }
        else {
          text = v.toString();
          numeric[c] = false;
          anyValue[c] = true;
        }
        cells[r][c] = markdownCell(text);
        width[c] = Math.max(width[c], cells[r][c].length());
      }
    }
    for (int c = 0; c < cols; c++) {
      numeric[c] = numeric[c] && anyValue[c];
    }
    markdownRow(out, head, width, numeric);
    out.append('|');
    for (int c = 0; c < cols; c++) {
      out.append(' ');
      for (int i = 0; i < width[c] - 1; i++) {
        out.append('-');
      }
      out.append(numeric[c] ? ':' : '-');
      out.append(" |");
    }
    out.append('\n');
    for (int r = 0; r < rowCount; r++) {
      markdownRow(out, cells[r], width, numeric);
    }
  }

  private static void markdownRow(Appendable out, String[] cells, int[] width, boolean[] right) throws IOException {
    out.append('|');
    for (int c = 0; c < cells.length; c++) {
      out.append(' ');
      int pad = width[c] - cells[c].length();
      if (right[c]) {
        spaces(out, pad);
      }
      out.append(cells[c]);
      if (!right[c]) {
        spaces(out, pad);
      }
      out.append(" |");
    }
    out.append('\n');
  }

  private static void spaces(Appendable out, int n) throws IOException {
    for (int i = 0; i < n; i++) {
      out.append(' ');
    }
  }

  /** Tekst komorki: | i \ poprzedzone \, nowe linie jako &lt;br&gt;. */
  static String markdownCell(String s) {
    if (s == null) {
      return "";
    }
    StringBuilder sb = new StringBuilder(s.length());
    for (int i = 0; i < s.length(); i++) {
      char ch = s.charAt(i);
      if (ch == '\r') {
        if (i + 1 < s.length() && s.charAt(i + 1) == '\n') {
          i++;
        }
        sb.append("<br>");
      }
      else if (ch == '\n') {
        sb.append("<br>");
      }
      else if (ch == '|' || ch == '\\') {
        sb.append('\\').append(ch);
      }
      else if (ch == '\t') {
        sb.append(' ');
      }
      else {
        sb.append(ch);
      }
    }
    return sb.toString();
  }

}

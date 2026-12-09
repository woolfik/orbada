package pl.mpak.orbada.util;

import java.io.Reader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * ORBADA: literaly i identyfikatory SQL dla skryptow (porownanie danych I2, edycja danych F16).
 * Czyste JDBC, bez Swinga.
 */
public class SqlLiterals {

  /** Cechy bazy potrzebne do literalow i identyfikatorow */
  public static class Dialect {
    public String product = "";
    public String quote = "\"";
    public boolean upper = true;
    public boolean lower;

    public boolean is(String name) {
      return product.toLowerCase(Locale.ROOT).contains(name);
    }

    /** Wypelnia cechy z metadanych polaczenia */
    public void fill(Connection conn) throws SQLException {
      DatabaseMetaData md = conn.getMetaData();
      product = md.getDatabaseProductName() == null ? "" : md.getDatabaseProductName();
      try {
        String q = md.getIdentifierQuoteString();
        quote = q == null || q.trim().length() == 0 ? "" : q.trim();
        upper = md.storesUpperCaseIdentifiers();
        lower = md.storesLowerCaseIdentifiers();
      } catch (SQLException ex) {
        // zostaja domyslne
      }
    }

    public static Dialect of(Connection conn) throws SQLException {
      Dialect d = new Dialect();
      d.fill(conn);
      return d;
    }
  }

  private static final Pattern PLAIN_ID = Pattern.compile("[A-Za-z_][A-Za-z0-9_$#]*");

  /** Nazwa - w cudzyslowie, gdy nie jest zwyklym identyfikatorem w wielkosci liter bazy */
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

  /**
   * Wartosc z bazy lub z komorki tabeli w postaci, ktora rozumie literal():
   * liczby jako BigDecimal (NaN / nieskonczonosc jako tekst), daty jako Timestamp, LOB-y jako tekst / bajty.
   */
  public static Object value(Object v) throws SQLException {
    if (v == null) {
      return null;
    }
    if (v instanceof BigDecimal || v instanceof Boolean || v instanceof byte[] || v instanceof Time || v instanceof Timestamp) {
      return v;
    }
    if (v instanceof BigInteger) {
      return new BigDecimal((BigInteger) v);
    }
    if (v instanceof Double || v instanceof Float) {
      double x = ((Number) v).doubleValue();
      if (Double.isNaN(x) || Double.isInfinite(x)) {
        return v.toString();
      }
      return new BigDecimal(v.toString());
    }
    if (v instanceof Number) {
      try {
        return new BigDecimal(v.toString());
      } catch (NumberFormatException ex) {
        return v.toString();
      }
    }
    if (v instanceof java.util.Date) {
      return new Timestamp(((java.util.Date) v).getTime());
    }
    if (v instanceof Clob) {
      Clob c = (Clob) v;
      long len = c.length();
      return len == 0 ? "" : c.getSubString(1, (int) Math.min(len, Integer.MAX_VALUE));
    }
    if (v instanceof Blob) {
      Blob b = (Blob) v;
      long len = b.length();
      return len == 0 ? new byte[0] : b.getBytes(1, (int) Math.min(len, Integer.MAX_VALUE));
    }
    if (v instanceof Reader) {
      try {
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[8192];
        int n;
        while ((n = ((Reader) v).read(buf)) > 0) {
          sb.append(buf, 0, n);
        }
        return sb.toString();
      } catch (java.io.IOException ex) {
        throw new SQLException(ex);
      }
    }
    return v.toString();
  }

  /** Literal SQL wartosci (po value()) dla danej bazy; sqlType - typ kolumny z java.sql.Types */
  public static String literal(Dialect d, int sqlType, String typeName, Object v) {
    if (v == null) {
      return "NULL";
    }
    if (v instanceof String && isNumber(sqlType)) {
      try {
        v = new BigDecimal(((String) v).trim());
      } catch (NumberFormatException ex) {
        // zostaje tekst (np. NaN)
      }
    }
    if (v instanceof BigDecimal) {
      return canonical(v);
    }
    if (v instanceof Boolean) {
      return ((Boolean) v).booleanValue() ? "TRUE" : "FALSE";
    }
    if (v instanceof Timestamp) {
      Timestamp t = (Timestamp) v;
      boolean dateOnly = sqlType == Types.DATE && midnight(t);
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
    if (d.is("oracle") && isFloat(sqlType)) {
      // NaN / nieskonczonosc z BINARY_DOUBLE / BINARY_FLOAT (BINARY_FLOAT to typ 100)
      String prefix = sqlType == 100 || "BINARY_FLOAT".equalsIgnoreCase(typeName) ? "BINARY_FLOAT_" : "BINARY_DOUBLE_";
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

  private static boolean isNumber(int type) {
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
        return true;
      default:
        return false;
    }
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
  public static String string(Dialect d, String s) {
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

  /** Tekst kanoniczny wartosci: liczby bez zer na koncu, bajty szesnastkowo, czas jako timestampText */
  public static String canonical(Object v) {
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

  /** yyyy-MM-dd HH:mm:ss[.fffffffff] bez zer na koncu ulamka */
  public static String timestampText(Timestamp t) {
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

  public static String hex(byte[] b) {
    char[] digits = "0123456789ABCDEF".toCharArray();
    StringBuilder sb = new StringBuilder(b.length * 2);
    for (byte x : b) {
      sb.append(digits[(x >> 4) & 15]).append(digits[x & 15]);
    }
    return sb.toString();
  }
}

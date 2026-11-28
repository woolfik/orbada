package pl.mpak.usedb.script;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * ORBADA (I27): zgodnosc ze skryptami SQL*Plus - funkcje bez bazy danych: rozpoznawanie polecen SQL*Plus,
 * podstawianie zmiennych (&amp;x, &amp;&amp;x), rozpoznawanie blokow PL/SQL (konczonych "/"), parsowanie argumentow
 * DEFINE, ACCEPT, SPOOL i @plik.
 */
public final class SqlPlus {

  /** Polecenia SQL*Plus: pelna nazwa i najkrotszy dopuszczalny skrot */
  private final static Object[][] COMMANDS = {
    {"REMARK", 3}, {"PROMPT", 3}, {"DEFINE", 3}, {"UNDEFINE", 5}, {"SET", 3}, {"SPOOL", 3}, {"START", 3},
    {"WHENEVER", 8}, {"EXIT", 4}, {"QUIT", 4}, {"EXECUTE", 4}, {"ACCEPT", 3}, {"SHOW", 3}, {"CONNECT", 4},
    {"DISCONNECT", 4}, {"VARIABLE", 3}, {"PRINT", 3}, {"COLUMN", 3}, {"TTITLE", 3}, {"BTITLE", 3},
    {"BREAK", 3}, {"COMPUTE", 4}, {"CLEAR", 2}, {"PAUSE", 3}, {"HOST", 2}, {"DESCRIBE", 4}, {"TIMING", 4},
    {"SAVE", 3}, {"GET", 3}, {"EDIT", 2}, {"LIST", 1}, {"RUN", 1}, {"INPUT", 1}, {"APPEND", 1}, {"CHANGE", 1},
    {"DEL", 3}, {"PASSWORD", 5}, {"STORE", 5}, {"REPHEADER", 4}, {"REPFOOTER", 4}, {"ATTRIBUTE", 4},
    {"COPY", 4}, {"STARTUP", 7}, {"SHUTDOWN", 8}, {"HELP", 4}
  };

  /** Pytanie o wartosc zmiennej podstawienia; null - przerwanie */
  public interface Asker {
    String ask(String name);
  }

  public static final class Accept {
    public String name;
    public String prompt;
    public String defaultValue;
    public boolean hide;
  }

  public static final class Include {
    public String file;
    public List<String> params = new ArrayList<String>();
  }

  public static final class Spool {
    /** null - SPOOL OFF */
    public String file;
    public boolean append;
  }

  private SqlPlus() {
  }

  /**
   * Nazwa polecenia SQL*Plus (pelna, wielkimi literami; "@" i "@@" dla wywolania pliku), jesli linia nim jest,
   * w przeciwnym razie null. SET TRANSACTION/ROLE/CONSTRAINT(S) to SQL.
   */
  public static String command(String line) {
    String t = ltrim(line);
    if (t.length() == 0) {
      return null;
    }
    char c0 = t.charAt(0);
    if (c0 == '@') {
      return t.startsWith("@@") ? "@@" : "@";
    }
    if (c0 == '!' || c0 == '$') {
      return "HOST";
    }
    int e = 0;
    while (e < t.length() && Character.isLetter(t.charAt(e))) {
      e++;
    }
    if (e == 0 || (e < t.length() && !Character.isWhitespace(t.charAt(e)) && t.charAt(e) != ';')) {
      return null;
    }
    String w = t.substring(0, e).toUpperCase(Locale.ROOT);
    for (Object[] c : COMMANDS) {
      String full = (String)c[0];
      if (w.length() >= ((Integer)c[1]).intValue() && full.startsWith(w)) {
        if (full.equals("SET")) {
          List<String> a = tokens(stripSemicolon(args(line)));
          String o = a.isEmpty() ? "" : a.get(0).toUpperCase(Locale.ROOT);
          if (o.equals("TRANSACTION") || o.equals("ROLE") || o.equals("CONSTRAINT") || o.equals("CONSTRAINTS")) {
            return null;
          }
        }
        return full;
      }
    }
    return null;
  }

  /** Tekst za nazwa polecenia (za "@"/"@@"), bez odstepow na brzegach */
  public static String args(String line) {
    String t = ltrim(line);
    if (t.startsWith("@@")) {
      return t.substring(2).trim();
    }
    if (t.startsWith("@") || t.startsWith("!") || t.startsWith("$")) {
      return t.substring(1).trim();
    }
    int e = 0;
    while (e < t.length() && Character.isLetter(t.charAt(e))) {
      e++;
    }
    return t.substring(e).trim();
  }

  public static String stripSemicolon(String s) {
    String t = s.trim();
    while (t.endsWith(";")) {
      t = t.substring(0, t.length() - 1).trim();
    }
    return t;
  }

  /** Podstawia &amp;x i &amp;&amp;x (&amp;&amp; zapamietuje wartosc). Zwraca null, gdy pytanie przerwano. */
  public static String substitute(String line, char defineChar, char concatChar, Map<String, String> defines, Asker asker) {
    if (line.indexOf(defineChar) < 0) {
      return line;
    }
    StringBuilder sb = new StringBuilder(line.length() + 16);
    int n = line.length();
    int i = 0;
    while (i < n) {
      char c = line.charAt(i);
      if (c != defineChar) {
        sb.append(c);
        i++;
        continue;
      }
      int j = i + 1;
      boolean keep = j < n && line.charAt(j) == defineChar;
      if (keep) {
        j++;
      }
      int s = j;
      while (j < n && isNameChar(line.charAt(j))) {
        j++;
      }
      if (j == s) {
        sb.append(line, i, j);
        i = j;
        continue;
      }
      String name = line.substring(s, j);
      String key = name.toUpperCase(Locale.ROOT);
      if (concatChar != 0 && j < n && line.charAt(j) == concatChar) {
        j++;
      }
      String value = defines.get(key);
      if (value == null) {
        value = asker == null ? null : asker.ask(name);
        if (value == null) {
          return null;
        }
        if (keep) {
          defines.put(key, value);
        }
      }
      sb.append(value);
      i = j;
    }
    return sb.toString();
  }

  public static boolean isNameChar(char c) {
    return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
  }

  /**
   * Czy polecenie jest blokiem PL/SQL (konczonym w SQL*Plus linia "/"): begin, declare, create [or replace]
   * [editionable|noneditionable] procedure/function/package/trigger/type/library/java.
   */
  public static boolean isPlsql(String sql) {
    Boolean b = plsqlDecided(sql);
    return b != null && b.booleanValue();
  }

  /** Jak isPlsql, ale null, gdy z poczatku tekstu nie da sie jeszcze rozstrzygnac (np. samo "create or") */
  public static Boolean plsqlDecided(String sql) {
    List<String> w = words(sql, 5);
    if (w.isEmpty()) {
      return null;
    }
    String a = w.get(0);
    if (a.equals("BEGIN") || a.equals("DECLARE")) {
      return Boolean.TRUE;
    }
    if (!a.equals("CREATE")) {
      return Boolean.FALSE;
    }
    int k = 1;
    if (k < w.size() && w.get(k).equals("OR")) {
      k += 2;
    }
    if (k < w.size() && (w.get(k).equals("EDITIONABLE") || w.get(k).equals("NONEDITIONABLE"))) {
      k++;
    }
    if (k >= w.size()) {
      return w.size() >= 5 ? Boolean.FALSE : null;
    }
    String t = w.get(k);
    return Boolean.valueOf(t.equals("PROCEDURE") || t.equals("FUNCTION") || t.equals("PACKAGE") || t.equals("TRIGGER")
      || t.equals("TYPE") || t.equals("LIBRARY") || t.equals("JAVA") || t.equals("AND"));
  }

  /**
   * Obiekt tworzony poleceniem PL/SQL: {typ jak w ALL_ERRORS, wlasciciel albo null, nazwa}; null, gdy to nie
   * procedura/funkcja/pakiet/wyzwalacz/typ.
   */
  public static String[] plsqlObject(String sql) {
    List<String> t = tokens(sql, 12, true);
    if (t.isEmpty() || !t.get(0).equals("CREATE")) {
      return null;
    }
    int k = 1;
    if (k + 1 < t.size() && t.get(k).equals("OR") && t.get(k + 1).equals("REPLACE")) {
      k += 2;
    }
    if (k < t.size() && (t.get(k).equals("EDITIONABLE") || t.get(k).equals("NONEDITIONABLE"))) {
      k++;
    }
    if (k >= t.size()) {
      return null;
    }
    String type = t.get(k++);
    if (!(type.equals("PROCEDURE") || type.equals("FUNCTION") || type.equals("PACKAGE") || type.equals("TRIGGER")
      || type.equals("TYPE"))) {
      return null;
    }
    if ((type.equals("PACKAGE") || type.equals("TYPE")) && k < t.size() && t.get(k).equals("BODY")) {
      type = type + " BODY";
      k++;
    }
    if (k >= t.size()) {
      return null;
    }
    String owner = null;
    String name = t.get(k++);
    if (k + 1 < t.size() && t.get(k).equals(".")) {
      owner = name;
      name = t.get(k + 1);
    }
    if (!isIdentifier(name) || (owner != null && !isIdentifier(owner))) {
      return null;
    }
    return new String[] {type, owner == null ? null : unquote(owner), unquote(name)};
  }

  private static boolean isIdentifier(String s) {
    return s.length() > 0 && (s.charAt(0) == '"' || isNameChar(s.charAt(0)));
  }

  static String unquote(String s) {
    return s.startsWith("\"") ? s.substring(1, s.length() - 1) : s;
  }

  /** Pierwsze slowa polecenia (wielkimi literami) z pominieciem komentarzy */
  static List<String> words(String sql, int max) {
    List<String> r = new ArrayList<String>();
    for (String s : tokens(sql, max * 3, false)) {
      if (Character.isLetter(s.charAt(0))) {
        r.add(s);
        if (r.size() >= max) {
          break;
        }
      } else {
        break;
      }
    }
    return r;
  }

  /**
   * Tokeny SQL bez komentarzy: slowa wielkimi literami, nazwy w cudzyslowie z cudzyslowem (wielkosc liter bez
   * zmian; withQuoted=false - sam znak "), pozostale znaki pojedynczo. Do rozpoznania poczatku polecenia.
   */
  static List<String> tokens(String sql, int max, boolean withQuoted) {
    List<String> r = new ArrayList<String>();
    int n = sql.length();
    int i = 0;
    while (i < n && r.size() < max) {
      char c = sql.charAt(i);
      if (Character.isWhitespace(c)) {
        i++;
      } else if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
        while (i < n && sql.charAt(i) != '\n') {
          i++;
        }
      } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
        int e = sql.indexOf("*/", i + 2);
        i = e < 0 ? n : e + 2;
      } else if (c == '"') {
        int e = sql.indexOf('"', i + 1);
        e = e < 0 ? n : e + 1;
        r.add(withQuoted ? sql.substring(i, e) : "\"");
        i = e;
      } else if (isNameChar(c)) {
        int s = i;
        while (i < n && isNameChar(sql.charAt(i))) {
          i++;
        }
        r.add(sql.substring(s, i).toUpperCase(Locale.ROOT));
      } else {
        r.add(String.valueOf(c));
        i++;
      }
    }
    return r;
  }

  /** Argumenty polecenia: rozdzielone odstepami, '...' i "..." jako jeden argument (podwojony cudzyslow - znak) */
  public static List<String> tokens(String s) {
    List<String> r = new ArrayList<String>();
    int n = s.length();
    int i = 0;
    while (i < n) {
      char c = s.charAt(i);
      if (Character.isWhitespace(c)) {
        i++;
        continue;
      }
      StringBuilder sb = new StringBuilder();
      if (c == '\'' || c == '"') {
        i++;
        while (i < n) {
          char d = s.charAt(i);
          if (d == c) {
            if (i + 1 < n && s.charAt(i + 1) == c) {
              sb.append(c);
              i += 2;
              continue;
            }
            i++;
            break;
          }
          sb.append(d);
          i++;
        }
      } else {
        while (i < n && !Character.isWhitespace(s.charAt(i))) {
          sb.append(s.charAt(i));
          i++;
        }
      }
      r.add(sb.toString());
    }
    return r;
  }

  /** Skrot slowa SQL*Plus: word jest poczatkiem full i ma co najmniej min znakow */
  public static boolean abbr(String word, String full, int min) {
    String w = word.toUpperCase(Locale.ROOT);
    return w.length() >= min && full.startsWith(w);
  }

  /** DEFINE: null - lista wszystkich, {nazwa, null} - pokaz jedna, {nazwa, wartosc} - ustaw */
  public static String[] parseDefine(String args) {
    String a = stripSemicolon(args);
    if (a.length() == 0) {
      return null;
    }
    int e = 0;
    while (e < a.length() && isNameChar(a.charAt(e))) {
      e++;
    }
    String name = a.substring(0, e);
    String rest = a.substring(e).trim();
    if (!rest.startsWith("=")) {
      return new String[] {name, null};
    }
    List<String> t = tokens(rest.substring(1));
    return new String[] {name, t.isEmpty() ? "" : t.get(0)};
  }

  /** ACCEPT zmienna [NUM|CHAR|DATE] [FOR[MAT] f] [DEF[AULT] d] [PROMPT tekst|NOPR[OMPT]] [HIDE] */
  public static Accept parseAccept(String args) {
    List<String> t = tokens(stripSemicolon(args));
    if (t.isEmpty()) {
      return null;
    }
    Accept a = new Accept();
    a.name = t.get(0);
    for (int i = 1; i < t.size(); i++) {
      String w = t.get(i);
      if (abbr(w, "DEFAULT", 3) && i + 1 < t.size()) {
        a.defaultValue = t.get(++i);
      } else if (abbr(w, "PROMPT", 3) && i + 1 < t.size()) {
        a.prompt = t.get(++i);
      } else if (abbr(w, "FORMAT", 3) && i + 1 < t.size()) {
        i++;
      } else if (abbr(w, "HIDE", 4)) {
        a.hide = true;
      }
    }
    return a;
  }

  /** @plik [parametry], START plik [parametry]; bez rozszerzenia - .sql */
  public static Include parseInclude(String args) {
    List<String> t = tokens(stripSemicolon(args));
    if (t.isEmpty()) {
      return null;
    }
    Include r = new Include();
    r.file = withExtension(t.get(0), ".sql");
    for (int i = 1; i < t.size(); i++) {
      r.params.add(t.get(i));
    }
    return r;
  }

  /** SPOOL plik [CRE[ATE]|REP[LACE]|APP[END]] | SPOOL OFF/OUT; bez rozszerzenia - .lst */
  public static Spool parseSpool(String args) {
    List<String> t = tokens(stripSemicolon(args));
    Spool r = new Spool();
    if (t.isEmpty() || t.get(0).equalsIgnoreCase("OFF") || t.get(0).equalsIgnoreCase("OUT")) {
      return r;
    }
    r.file = withExtension(t.get(0), ".lst");
    r.append = t.size() > 1 && abbr(t.get(1), "APPEND", 3);
    return r;
  }

  static String withExtension(String file, String ext) {
    int slash = Math.max(file.lastIndexOf('/'), file.lastIndexOf('\\'));
    return file.indexOf('.', slash + 1) < 0 ? file + ext : file;
  }

  private static String ltrim(String s) {
    int i = 0;
    while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
      i++;
    }
    return s.substring(i);
  }

}

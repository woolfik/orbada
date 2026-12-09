package pl.mpak.orbada.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * ORBADA (F16): rozpoznaje zapytanie SELECT z jednej tabeli (bez zlaczen, podzapytan w FROM,
 * GROUP BY, DISTINCT, UNION), ktorego wynik mozna edytowac. Bez Swinga i bez bazy - testowalne.
 */
public class SingleTableSelect {

  /** Czesc nazwy obiektu: tekst bez cudzyslowow i informacja, czy byl w cudzyslowie */
  public static class Name {
    public final String text;
    public final boolean quoted;

    public Name(String text, boolean quoted) {
      this.text = text;
      this.quoted = quoted;
    }

    @Override
    public String toString() {
      return quoted ? "\"" + text + "\"" : text;
    }
  }

  /** Wynik: nazwa tabeli (1-3 czesci) albo kod bledu */
  public static class Result {
    /** null - zapytanie nadaje sie do edycji */
    public String error;
    /** slowo, przy ktorym odrzucono zapytanie (do komunikatu) */
    public String word;
    public final List<Name> parts = new ArrayList<Name>();

    public boolean isOk() {
      return error == null;
    }

    public Name table() {
      return parts.isEmpty() ? null : parts.get(parts.size() - 1);
    }

    public Name schema() {
      return parts.size() >= 2 ? parts.get(parts.size() - 2) : null;
    }

    public Name catalog() {
      return parts.size() >= 3 ? parts.get(parts.size() - 3) : null;
    }
  }

  public static final String ERR_NOT_SELECT = "not-select";
  public static final String ERR_MANY_STATEMENTS = "many-statements";
  public static final String ERR_NO_FROM = "no-from";
  public static final String ERR_SUBQUERY = "subquery";
  public static final String ERR_MANY_TABLES = "many-tables";
  public static final String ERR_GROUP = "group";
  public static final String ERR_DISTINCT = "distinct";
  public static final String ERR_SET = "set";
  public static final String ERR_DBLINK = "dblink";

  /** Slowa, ktore po nazwie tabeli nie sa aliasem */
  private static final Set<String> NOT_ALIAS = new HashSet<String>(Arrays.asList(
    "where", "order", "group", "having", "union", "intersect", "except", "minus", "for", "limit", "offset",
    "fetch", "join", "inner", "left", "right", "full", "cross", "natural", "outer", "start", "connect",
    "window", "qualify", "sample", "partition", "pivot", "unpivot", "tablesample", "using", "on", "apply",
    "with", "as", "lateral", "straight_join", "model", "into", "lock", "nolock"));

  /** Slowa dozwolone za nazwa tabeli (i aliasem) */
  private static final Set<String> AFTER_TABLE = new HashSet<String>(Arrays.asList(
    "where", "order", "for", "limit", "offset", "fetch", "start", "connect", "lock"));

  private static class Token {
    final String text;
    final boolean quoted;
    final boolean word;
    final int depth;

    Token(String text, boolean quoted, boolean word, int depth) {
      this.text = text;
      this.quoted = quoted;
      this.word = word;
      this.depth = depth;
    }

    boolean is(String w) {
      return word && !quoted && text.equalsIgnoreCase(w);
    }

    String lower() {
      return text.toLowerCase(Locale.ROOT);
    }
  }

  public static Result parse(String sql) {
    Result r = new Result();
    List<Token> t = tokens(sql == null ? "" : sql);
    // sredniki na koncu
    while (!t.isEmpty() && t.get(t.size() - 1).text.equals(";") && !t.get(t.size() - 1).quoted) {
      t.remove(t.size() - 1);
    }
    if (t.isEmpty() || !t.get(0).is("select")) {
      return fail(r, ERR_NOT_SELECT, t.isEmpty() ? null : t.get(0).text);
    }
    int from = -1;
    for (int i = 0; i < t.size(); i++) {
      Token k = t.get(i);
      if (k.text.equals(";") && !k.quoted) {
        return fail(r, ERR_MANY_STATEMENTS, ";");
      }
      if (k.depth != 0) {
        continue;
      }
      if (from < 0 && (k.is("distinct") || k.is("unique"))) {
        return fail(r, ERR_DISTINCT, k.text);
      }
      if (from < 0 && k.is("from")) {
        from = i;
      }
      if (from >= 0 && (k.is("group") || k.is("having"))) {
        return fail(r, ERR_GROUP, k.text);
      }
      if (k.is("union") || k.is("intersect") || k.is("except") || k.is("minus")) {
        return fail(r, ERR_SET, k.text);
      }
    }
    if (from < 0 || from + 1 >= t.size()) {
      return fail(r, ERR_NO_FROM, null);
    }
    int i = from + 1;
    Token k = t.get(i);
    if (k.text.equals("(") && !k.quoted) {
      return fail(r, ERR_SUBQUERY, "(");
    }
    if (!k.word || (!k.quoted && NOT_ALIAS.contains(k.lower()))) {
      return fail(r, ERR_NO_FROM, k.text);
    }
    r.parts.add(new Name(k.text, k.quoted));
    i++;
    while (i + 1 < t.size() && t.get(i).text.equals(".") && t.get(i + 1).word) {
      r.parts.add(new Name(t.get(i + 1).text, t.get(i + 1).quoted));
      i += 2;
    }
    if (r.parts.size() > 3) {
      return fail(r, ERR_NO_FROM, null);
    }
    if (i < t.size() && t.get(i).text.equals("@")) {
      return fail(r, ERR_DBLINK, "@");
    }
    if (i < t.size() && t.get(i).text.equals("(") && !t.get(i).quoted) {
      // funkcja tablicowa
      return fail(r, ERR_SUBQUERY, "(");
    }
    // alias
    if (i < t.size() && t.get(i).is("as")) {
      i++;
      if (i < t.size() && t.get(i).word) {
        i++;
      }
    } else if (i < t.size() && t.get(i).word && (t.get(i).quoted || !NOT_ALIAS.contains(t.get(i).lower()))) {
      i++;
    }
    if (i < t.size()) {
      Token n = t.get(i);
      if (!(n.word && !n.quoted && AFTER_TABLE.contains(n.lower()))) {
        r.parts.clear();
        return fail(r, ERR_MANY_TABLES, n.text);
      }
    }
    return r;
  }

  private static Result fail(Result r, String error, String word) {
    r.error = error;
    r.word = word;
    r.parts.clear();
    return r;
  }

  private static List<Token> tokens(String s) {
    List<Token> list = new ArrayList<Token>();
    int depth = 0;
    int i = 0;
    int n = s.length();
    while (i < n) {
      char c = s.charAt(i);
      if (Character.isWhitespace(c)) {
        i++;
      } else if (c == '-' && i + 1 < n && s.charAt(i + 1) == '-') {
        while (i < n && s.charAt(i) != '\n') {
          i++;
        }
      } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
        int e = s.indexOf("*/", i + 2);
        i = e < 0 ? n : e + 2;
      } else if (c == '\'') {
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
        list.add(new Token("'", false, false, depth));
        i = Math.min(n, j + 1);
      } else if (c == '"' || c == '`' || c == '[') {
        char close = c == '[' ? ']' : c;
        StringBuilder sb = new StringBuilder();
        int j = i + 1;
        while (j < n) {
          if (s.charAt(j) == close) {
            // podwojony znak zamkniecia to znak w nazwie: "" `` ]]
            if (j + 1 < n && s.charAt(j + 1) == close) {
              sb.append(close);
              j += 2;
              continue;
            }
            break;
          }
          sb.append(s.charAt(j));
          j++;
        }
        list.add(new Token(sb.toString(), true, true, depth));
        i = Math.min(n, j + 1);
      } else if (Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#') {
        int j = i;
        while (j < n && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_' || s.charAt(j) == '$' || s.charAt(j) == '#')) {
          j++;
        }
        list.add(new Token(s.substring(i, j), false, true, depth));
        i = j;
      } else {
        if (c == ')') {
          depth = Math.max(0, depth - 1);
        }
        list.add(new Token(String.valueOf(c), false, false, depth));
        if (c == '(') {
          depth++;
        }
        i++;
      }
    }
    return list;
  }
}

package pl.mpak.orbada.util.sql;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * ORBADA (ROADMAP I5): formater SQL i PL/SQL (Oracle; zwykly SQL innych baz tez).
 * <p>Uklad "rzeki": slowa klauzul wyrownane do prawej do slowa SELECT (from/where/and pod select), lista
 * kolumn po jednej w wierszu, podzapytania od kolumny za nawiasem, bloki PL/SQL (declare/begin/exception/end,
 * if/loop/case, podprogramy w pakietach) z wcieciem. Zmienia tylko odstepy miedzy tokenami i wielkosc liter
 * slow kluczowych - komentarze, literaly, identyfikatory w cudzyslowie, linie SQL*Plus i "/" zostaja.
 * <p>Wynik nie ma pustych linii wewnatrz polecenia (edytor Orbady dzieli tekst na polecenia po pustych liniach);
 * puste linie miedzy poleceniami sa zachowane.
 * <p>Zabezpieczenie: wynik jest ponownie dzielony na tokeny i porownywany z wejsciem - przy jakiejkolwiek
 * roznicy (poza wielkoscia liter slow) zwracany jest tekst wejsciowy bez zmian.
 */
public final class SqlFormatter {

  public enum KeywordCase { UPPER, LOWER, UNCHANGED }

  public static final class Options {
    public KeywordCase keywordCase = KeywordCase.LOWER;
    /** Wciecie blokow PL/SQL i podrzednych wierszy */
    public int indent = 2;
    /** Lista select/from/set/with po jednym elemencie w wierszu */
    public boolean breakLists = true;
    /** ON zlaczenia na koncu linii JOIN (warunki AND/OR pod nim); false - ON w nowej linii jak WHERE */
    public boolean joinOnSameLine = true;
  }

  /** Szerokosc "rzeki": slowa klauzul koncza sie w kolumnie bazowej + 6 (dlugosc slowa SELECT) */
  private final static int W = 6;

  public static String format(String sql) {
    return format(sql, new Options());
  }

  public static String format(String sql, Options options) {
    if (sql == null || sql.trim().length() == 0) {
      return sql;
    }
    // nigdy nie rzuca: przy bledzie albo roznicy tokenow - tekst wejsciowy
    try {
      String result = new SqlFormatter(sql, options == null ? new Options() : options).run();
      return sameTokens(sql, result) ? result : sql;
    } catch (RuntimeException ex) {
      return sql;
    }
  }

  /** Uklad bez zabezpieczenia (testy) */
  static String layout(String sql, Options options) {
    return new SqlFormatter(sql, options).run();
  }

  /** Czy oba teksty maja te same tokeny (slowa bez wzgledu na wielkosc liter) */
  static boolean sameTokens(String a, String b) {
    List<Token> ta = tokenize(a);
    List<Token> tb = tokenize(b);
    if (ta.size() != tb.size()) {
      return false;
    }
    for (int i = 0; i < ta.size(); i++) {
      Token x = ta.get(i);
      Token y = tb.get(i);
      if (x.type != y.type) {
        return false;
      }
      boolean same = x.type == T_WORD ? x.text.equalsIgnoreCase(y.text) : x.text.equals(y.text);
      if (!same) {
        return false;
      }
    }
    return true;
  }

  // ===================================================================================================== tokeny

  final static int T_WORD = 1;
  final static int T_QUOTED = 2;
  final static int T_STRING = 3;
  final static int T_NUMBER = 4;
  final static int T_LINE_COMMENT = 5;
  final static int T_BLOCK_COMMENT = 6;
  final static int T_OP = 7;
  final static int T_LPAREN = 8;
  final static int T_RPAREN = 9;
  final static int T_COMMA = 10;
  final static int T_SEMI = 11;
  final static int T_DOT = 12;
  /** "/" sam w wierszu - koniec bloku PL/SQL w skrypcie */
  final static int T_SLASH_LINE = 13;
  final static int T_BIND = 14;
  /** "(+)" - zlaczenie zewnetrzne Oracle */
  final static int T_OUTER_JOIN = 15;
  /** &zmienna, &&zmienna (SQL*Plus) */
  final static int T_SUBST = 16;

  static final class Token {
    final int type;
    final String text;
    final String lower;
    final int start;
    final int end;
    /** Liczba znakow nowej linii miedzy poprzednim tokenem a tym */
    final int newlines;
    /** Pusta linia miedzy poprzednim tokenem znaczacym (nie komentarzem) a tym */
    boolean blankBefore;
    Token(int type, String text, int start, int end, int newlines) {
      this.type = type;
      this.text = text;
      this.lower = text.toLowerCase(Locale.ROOT);
      this.start = start;
      this.end = end;
      this.newlines = newlines;
    }
    boolean isComment() {
      return type == T_LINE_COMMENT || type == T_BLOCK_COMMENT;
    }
    boolean is(String word) {
      return type == T_WORD && lower.equals(word);
    }
    @Override
    public String toString() {
      return text;
    }
  }

  private final static String[] OPS2 = {"||", ":=", "=>", "<=", ">=", "<>", "!=", "^=", "~=", "**", "..", "<<", ">>"};

  static List<Token> tokenize(String s) {
    List<Token> list = new ArrayList<Token>();
    int n = s.length();
    int i = 0;
    int newlines = 0;
    boolean lineBlank = true;
    boolean blank = false;
    while (i < n) {
      char c = s.charAt(i);
      if (c == '\n') {
        newlines++;
        lineBlank = true;
        i++;
        continue;
      }
      if (Character.isWhitespace(c)) {
        i++;
        continue;
      }
      if (newlines >= 2) {
        blank = true;
      }
      int st = i;
      int type;
      char d = i + 1 < n ? s.charAt(i + 1) : '\0';
      if (c == '-' && d == '-') {
        int e = s.indexOf('\n', i);
        i = e < 0 ? n : e;
        while (i > st && s.charAt(i - 1) == '\r') {
          i--;
        }
        type = T_LINE_COMMENT;
      } else if (c == '/' && d == '*') {
        int e = s.indexOf("*/", i + 2);
        i = e < 0 ? n : e + 2;
        type = T_BLOCK_COMMENT;
      } else if (c == '/' && lineBlank && restOfLineBlank(s, i + 1)) {
        i++;
        type = T_SLASH_LINE;
      } else if (c == '\'') {
        i = endOfString(s, i);
        type = T_STRING;
      } else if (c == '"' || c == '`') {
        int e = s.indexOf(c, i + 1);
        while (e >= 0 && e + 1 < n && s.charAt(e + 1) == c) {
          e = s.indexOf(c, e + 2);
        }
        i = e < 0 ? n : e + 1;
        type = T_QUOTED;
      } else if (c == '$' && dollarTag(s, i) != null) {
        String tag = dollarTag(s, i);
        int e = s.indexOf(tag, i + tag.length());
        i = e < 0 ? n : e + tag.length();
        type = T_STRING;
      } else if (Character.isDigit(c) || (c == '.' && Character.isDigit(d))) {
        i = endOfNumber(s, i);
        type = T_NUMBER;
      } else if (Character.isLetter(c) || c == '_') {
        int j = i + 1;
        while (j < n && isWordPart(s.charAt(j))) {
          j++;
        }
        String w = s.substring(i, j).toLowerCase(Locale.ROOT);
        if (j < n && s.charAt(j) == '\'' && (w.equals("q") || w.equals("nq")) && j + 1 < n) {
          i = endOfQString(s, j);
          type = T_STRING;
        } else if (j < n && s.charAt(j) == '\'' && (w.equals("n") || w.equals("x") || w.equals("b") || w.equals("e"))) {
          i = endOfString(s, j);
          type = T_STRING;
        } else {
          i = j;
          type = T_WORD;
        }
      } else if (c == ':' && (Character.isLetterOrDigit(d) || d == '_')) {
        int j = i + 1;
        while (j < n && isWordPart(s.charAt(j))) {
          j++;
        }
        i = j;
        type = T_BIND;
      } else if (c == '&' && (d == '&' || Character.isLetterOrDigit(d) || d == '_')) {
        int j = i + 1;
        if (d == '&') {
          j++;
        }
        int k = j;
        while (j < n && isWordPart(s.charAt(j))) {
          j++;
        }
        if (j > k) {
          i = j;
          type = T_SUBST;
        } else {
          i = i + 1;
          type = T_OP;
        }
      } else if (c == '(' && outerJoinEnd(s, i) > 0) {
        i = outerJoinEnd(s, i);
        type = T_OUTER_JOIN;
      } else if (c == '(') {
        i++;
        type = T_LPAREN;
      } else if (c == ')') {
        i++;
        type = T_RPAREN;
      } else if (c == ',') {
        i++;
        type = T_COMMA;
      } else if (c == ';') {
        i++;
        type = T_SEMI;
      } else {
        String two = i + 2 <= n ? s.substring(i, i + 2) : "";
        boolean op2 = false;
        for (String o : OPS2) {
          if (o.equals(two)) {
            op2 = true;
            break;
          }
        }
        if (op2) {
          i += 2;
          type = T_OP;
        } else if (c == '.') {
          i++;
          type = T_DOT;
        } else {
          i++;
          type = T_OP;
        }
      }
      String text = s.substring(st, i);
      if (type == T_OUTER_JOIN) {
        text = "(+)";
      }
      Token t = new Token(type, text, st, i, newlines);
      if (!t.isComment()) {
        t.blankBefore = blank;
        blank = false;
      }
      list.add(t);
      newlines = 0;
      lineBlank = false;
    }
    return list;
  }

  private static boolean isWordPart(char c) {
    return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
  }

  private static boolean restOfLineBlank(String s, int i) {
    for (; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '\n') {
        return true;
      }
      if (!Character.isWhitespace(c)) {
        return false;
      }
    }
    return true;
  }

  private static int endOfString(String s, int i) {
    int n = s.length();
    int j = i + 1;
    while (j < n) {
      if (s.charAt(j) == '\'') {
        if (j + 1 < n && s.charAt(j + 1) == '\'') {
          j += 2;
          continue;
        }
        return j + 1;
      }
      j++;
    }
    return n;
  }

  /** q'[...]' - i wskazuje na apostrof po q */
  private static int endOfQString(String s, int i) {
    char open = s.charAt(i + 1);
    char close;
    switch (open) {
      case '[': close = ']'; break;
      case '{': close = '}'; break;
      case '(': close = ')'; break;
      case '<': close = '>'; break;
      default: close = open;
    }
    int e = s.indexOf(String.valueOf(close) + "'", i + 2);
    return e < 0 ? s.length() : e + 2;
  }

  /** $$ albo $znacznik$ (PostgreSQL) */
  private static String dollarTag(String s, int i) {
    int j = i + 1;
    while (j < s.length() && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_')) {
      j++;
    }
    if (j < s.length() && s.charAt(j) == '$' && (j == i + 1 || Character.isLetter(s.charAt(i + 1)) || s.charAt(i + 1) == '_')) {
      return s.substring(i, j + 1);
    }
    return null;
  }

  private static int endOfNumber(String s, int i) {
    int n = s.length();
    int j = i;
    while (j < n && Character.isDigit(s.charAt(j))) {
      j++;
    }
    if (j < n && s.charAt(j) == '.' && !(j + 1 < n && s.charAt(j + 1) == '.')) {
      j++;
      while (j < n && Character.isDigit(s.charAt(j))) {
        j++;
      }
    }
    if (j < n && (s.charAt(j) == 'e' || s.charAt(j) == 'E')) {
      int k = j + 1;
      if (k < n && (s.charAt(k) == '+' || s.charAt(k) == '-')) {
        k++;
      }
      if (k < n && Character.isDigit(s.charAt(k))) {
        j = k;
        while (j < n && Character.isDigit(s.charAt(j))) {
          j++;
        }
      }
    }
    if (j < n && "fFdD".indexOf(s.charAt(j)) >= 0 && !(j + 1 < n && isWordPart(s.charAt(j + 1)))) {
      j++;
    }
    return j;
  }

  /** "( + )" - indeks za nawiasem zamykajacym albo -1 */
  private static int outerJoinEnd(String s, int i) {
    int j = i + 1;
    while (j < s.length() && s.charAt(j) == ' ') {
      j++;
    }
    if (j >= s.length() || s.charAt(j) != '+') {
      return -1;
    }
    j++;
    while (j < s.length() && s.charAt(j) == ' ') {
      j++;
    }
    return j < s.length() && s.charAt(j) == ')' ? j + 1 : -1;
  }

  // ============================================================================================ slowa kluczowe

  private static Set<String> set(String words) {
    return new HashSet<String>(Arrays.asList(words.trim().split("\\s+")));
  }

  final static Set<String> KEYWORDS = set(
    "select from where group by having order union all intersect minus except distinct unique as and or not in is "
    + "null like escape between exists case when then else end join inner left right full outer cross natural apply lateral on "
    + "using insert into values update set delete merge matched with create replace table view index sequence "
    + "synonym procedure function package body trigger type alter drop truncate grant revoke to begin declare "
    + "exception if elsif loop while for forall return returning cursor open fetch close commit rollback savepoint "
    + "raise pragma constant default true false asc desc nulls first last next offset rows row only connect start "
    + "prior nocycle siblings level rownum rowid sysdate systimestamp number varchar2 varchar char nchar nvarchar2 "
    + "date timestamp interval clob blob nclob raw long integer int pls_integer binary_integer simple_integer "
    + "boolean float real decimal numeric smallint primary key foreign references constraint constraints check add "
    + "modify column comment rename cascade purge force editionable noneditionable compile after before instead of "
    + "each referencing new old statement compound pipelined deterministic parallel_enable result_cache authid "
    + "current_user definer bulk collect limit record ref varray nocopy out immediate execute exit continue goto "
    + "others over partition within any some rollup cube grouping sets read check option lock mode share exclusive "
    + "nowait wait skip locked global temporary preserve rows tablespace pivot unpivot record subtype");

  /** Po tych slowach "(" bez odstepu (funkcje i typy) */
  private final static Set<String> FUNC_KEYWORDS = set(
    "cast extract trim char varchar2 varchar nvarchar2 nchar number raw timestamp interval decimal numeric float "
    + "table replace left right coalesce nullif");

  /** Po tych slowach "+"/"-" jest jednoargumentowy */
  private final static Set<String> UNARY_AFTER = set(
    "select where and or not then else when return in between by like into values set case elsif if while "
    + "exit default having on");

  /** Polecenia SQL*Plus na poczatku linii - przepisywane bez zmian */
  private final static Set<String> SQLPLUS = set(
    "set prompt pro spool spo define def undefine undef rem remark exec execute whenever column col ttitle btitle "
    + "break compute pause accept acc host show sho var variable print clear start desc describe connect conn "
    + "disconnect disc timing store save get edit ed run repfooter repheader attribute archive recover startup "
    + "shutdown copy");

  /** SET jako polecenie SQL, nie SQL*Plus */
  private final static Set<String> SQL_SET = set("transaction role constraint constraints");

  private final static Set<String> DDL = set(
    "create alter drop truncate grant revoke comment rename analyze audit noaudit purge flashback lock explain call");

  // ================================================================================================== uklad

  private final Options o;
  private final List<Token> toks;
  private int pos;
  private final StringBuilder out = new StringBuilder();
  private int col;
  private boolean lineStart = true;
  private int lineIndent;
  /** Wymuszone przejscie do kolumny przed nastepnym tokenem (-1 - brak) */
  private int pendingBreak = -1;
  /** Po komentarzu wierszowym nastepny token musi byc w nowej linii (w kolumnie cont) */
  private boolean needNewline;
  /** Kolumna kontynuacji, gdy linie trzeba zlamac (komentarz wierszowy w srodku wyrazenia) */
  private int cont;
  /** Miedzy poleceniami najwyzszego poziomu - zachowujemy puste linie */
  private boolean topLevel = true;
  private Token prev;
  private Token prev2;
  private boolean noSpaceNext;

  private SqlFormatter(String sql, Options options) {
    this.o = options;
    this.source = sql;
    this.toks = tokenize(sql);
  }

  private String run() {
    while (la(0) != null) {
      int before = pos;
      topLevel = true;
      cont = 0;
      topStatement();
      if (pos == before) {
        // zabezpieczenie przed zapetleniem
        emit(next());
      }
    }
    flushComments();
    trimTrailing();
    return out.toString();
  }

  // ------------------------------------------------------------------------------------------- dostep do tokenow

  /** k-ty token znaczacy (bez komentarzy) od biezacej pozycji albo null */
  private Token la(int k) {
    for (int i = pos; i < toks.size(); i++) {
      if (!toks.get(i).isComment()) {
        if (k == 0) {
          return toks.get(i);
        }
        k--;
      }
    }
    return null;
  }

  private boolean laIs(int k, String word) {
    Token t = la(k);
    return t != null && t.is(word);
  }

  private String laWord(int k) {
    Token t = la(k);
    return t != null && t.type == T_WORD ? t.lower : null;
  }

  /** Wypisuje komentarze przed nastepnym tokenem znaczacym i zwraca ten token (zuzyty) */
  private Token next() {
    flushComments();
    return pos < toks.size() ? toks.get(pos++) : null;
  }

  private void flushComments() {
    while (pos < toks.size() && toks.get(pos).isComment()) {
      comment(toks.get(pos++));
    }
  }

  private void comment(Token t) {
    if (topLevel && t.newlines >= 2 && out.length() > 0) {
      blankLine();
    }
    boolean ownLine = t.newlines > 0 || out.length() == 0;
    if (ownLine) {
      newline(pendingBreak >= 0 ? pendingBreak : cont);
      writeRaw(t.text, false);
      if (t.type == T_LINE_COMMENT || nextOnNewLine()) {
        needNewline = true;
      }
    } else {
      writeRaw(t.text, true);
      if (t.type == T_LINE_COMMENT) {
        needNewline = true;
      }
    }
    prev2 = prev;
    prev = t;
  }

  private boolean nextOnNewLine() {
    return pos < toks.size() && toks.get(pos).newlines > 0;
  }

  // ---------------------------------------------------------------------------------------------------- wyjscie

  private void breakAt(int column) {
    pendingBreak = Math.max(0, column);
  }

  private void newline(int indent) {
    if (!lineStart) {
      trimTrailing();
      out.append('\n');
    }
    lineStart = true;
    lineIndent = Math.max(0, indent);
    col = lineIndent;
  }

  private void blankLine() {
    if (!lineStart) {
      trimTrailing();
      out.append('\n');
      lineStart = true;
    }
    if (out.length() > 0 && !(out.length() >= 2 && out.charAt(out.length() - 1) == '\n' && out.charAt(out.length() - 2) == '\n')) {
      out.append('\n');
    }
    col = lineIndent;
  }

  private void trimTrailing() {
    int n = out.length();
    while (n > 0 && out.charAt(n - 1) == ' ') {
      n--;
    }
    out.setLength(n);
  }

  /** Kolumna, w ktorej znalazlby sie nastepny token (z odstepem albo bez) */
  private int nextCol(boolean space) {
    if (pendingBreak >= 0) {
      return pendingBreak;
    }
    return lineStart ? lineIndent : col + (space ? 1 : 0);
  }

  private void writeRaw(String text, boolean space) {
    if (lineStart) {
      out.append(spaces(lineIndent));
      col = lineIndent;
      lineStart = false;
    } else if (space) {
      out.append(' ');
      col++;
    }
    out.append(text);
    int nl = text.lastIndexOf('\n');
    col = nl < 0 ? col + text.length() : text.length() - nl - 1;
  }

  private static String spaces(int n) {
    StringBuilder sb = new StringBuilder(n);
    for (int i = 0; i < n; i++) {
      sb.append(' ');
    }
    return sb.toString();
  }

  /** Wypisuje token znaczacy: wymuszone przejscia, odstep, wielkosc liter slow kluczowych */
  private void emit(Token t) {
    if (t == null) {
      return;
    }
    if (topLevel && t.blankBefore && out.length() > 0) {
      blankLine();
    }
    topLevel = false;
    if (pendingBreak >= 0) {
      newline(pendingBreak);
    } else if (needNewline) {
      newline(cont);
    }
    pendingBreak = -1;
    needNewline = false;
    String text = t.text;
    if (t.type == T_WORD && o.keywordCase != KeywordCase.UNCHANGED && KEYWORDS.contains(t.lower)) {
      text = o.keywordCase == KeywordCase.UPPER ? t.text.toUpperCase(Locale.ROOT) : t.lower;
    }
    boolean space = !lineStart && space(t);
    writeRaw(text, space);
    noSpaceNext = isUnary(t) || (t.type == T_OP && t.text.equals("<<"));
    prev2 = prev;
    prev = t;
  }

  private boolean isUnary(Token t) {
    if (t.type != T_OP || !(t.text.equals("-") || t.text.equals("+"))) {
      return false;
    }
    Token p = prev;
    if (p == null || p.isComment()) {
      return true;
    }
    if (p.type == T_OP || p.type == T_LPAREN || p.type == T_COMMA || p.type == T_SEMI) {
      return true;
    }
    return p.type == T_WORD && UNARY_AFTER.contains(p.lower);
  }

  private boolean space(Token t) {
    Token p = prev;
    if (p == null) {
      return false;
    }
    if (noSpaceNext) {
      return false;
    }
    switch (t.type) {
      case T_COMMA:
      case T_SEMI:
      case T_RPAREN:
      case T_DOT:
      case T_OUTER_JOIN:
        return false;
      default:
    }
    if (p.type == T_LPAREN || p.type == T_DOT) {
      return false;
    }
    if (t.type == T_OP && (t.text.equals("%") || t.text.equals("@"))) {
      return false;
    }
    if (p.type == T_OP && (p.text.equals("%") || p.text.equals("@"))) {
      return false;
    }
    if (t.type == T_OP && t.text.equals(">>")) {
      return false;
    }
    if (t.type == T_OP && t.text.equals("*") && p.type == T_LPAREN) {
      return false;
    }
    if (t.type == T_LPAREN) {
      if (p.type == T_WORD) {
        if (!KEYWORDS.contains(p.lower) || FUNC_KEYWORDS.contains(p.lower)) {
          // nazwa tabeli po into/table/references/on - z odstepem, funkcja - bez
          return prev2 != null && prev2.type == T_WORD
            && (prev2.is("into") || prev2.is("table") || prev2.is("references") || prev2.is("on") || prev2.is("view"))
            && !KEYWORDS.contains(p.lower);
        }
        return true;
      }
      return p.type != T_QUOTED && p.type != T_BIND && p.type != T_SUBST && p.type != T_RPAREN;
    }
    return true;
  }

  // ------------------------------------------------------------------------------------- polecenia najwyzszego poziomu

  private void topStatement() {
    Token t = la(0);
    if (t == null) {
      return;
    }
    if (t.type == T_SLASH_LINE) {
      breakAt(0);
      emit(next());
      needNewline = true;
      return;
    }
    if (t.type == T_SEMI) {
      emit(next());
      return;
    }
    if (isSqlPlusLine(t)) {
      sqlPlusLine();
      return;
    }
    breakAt(0);
    if (isPlsqlUnit()) {
      plsqlUnit();
    } else {
      sqlStatement(0, false, true);
      if (la(0) != null && la(0).type == T_SEMI) {
        emit(next());
      }
    }
    needNewline = true;
  }

  private boolean isSqlPlusLine(Token t) {
    if (t.type == T_OP && (t.text.equals("@") || t.text.equals("!"))) {
      return true;
    }
    if (t.type != T_WORD || !SQLPLUS.contains(t.lower)) {
      return false;
    }
    String n = laWord(1);
    if (t.lower.equals("set") && n != null && SQL_SET.contains(n)) {
      return false;
    }
    // nie "start with ..." (klauzula) ani "execute immediate" (PL/SQL)
    return !(n != null && ((t.lower.equals("start") && n.equals("with")) || n.equals("immediate")));
  }

  /** Linia SQL*Plus - przepisana bez zmian do konca wiersza */
  private void sqlPlusLine() {
    flushComments();
    Token t = toks.get(pos);
    String src = sourceOf();
    int e = src.indexOf('\n', t.start);
    if (e < 0) {
      e = src.length();
    }
    int last = pos;
    while (last < toks.size() && toks.get(last).start < e) {
      last++;
    }
    int end = toks.get(last - 1).end;
    if (topLevel && t.blankBefore && out.length() > 0) {
      blankLine();
    }
    topLevel = false;
    newline(0);
    pendingBreak = -1;
    needNewline = false;
    writeRaw(src.substring(t.start, end), false);
    prev2 = prev;
    prev = toks.get(last - 1);
    pos = last;
    needNewline = true;
  }

  /** Tekst wejsciowy - linie SQL*Plus przepisywane z oryginalu */
  private final String source;

  private String sourceOf() {
    return source;
  }

  private boolean isPlsqlUnit() {
    String w = laWord(0);
    if (w == null) {
      return false;
    }
    if (w.equals("declare") || w.equals("begin")) {
      return true;
    }
    if (!w.equals("create")) {
      return false;
    }
    for (int k = 1; k < 8; k++) {
      String x = laWord(k);
      if (x == null) {
        return false;
      }
      if (x.equals("or") || x.equals("replace") || x.equals("editionable") || x.equals("noneditionable")
        || x.equals("editioning")) {
        continue;
      }
      if (x.equals("procedure") || x.equals("function") || x.equals("package") || x.equals("trigger")) {
        return !postgresBody();
      }
      if (x.equals("type")) {
        return laIs(k + 1, "body");
      }
      return false;
    }
    return false;
  }

  /** "as $$ ... $$" (PostgreSQL) - nie PL/SQL */
  private boolean postgresBody() {
    for (int k = 1; k < 200; k++) {
      Token t = la(k);
      if (t == null || t.type == T_SEMI) {
        return false;
      }
      if ((t.is("as") || t.is("is")) && la(k + 1) != null && la(k + 1).type == T_STRING) {
        return true;
      }
    }
    return false;
  }

  // ------------------------------------------------------------------------------------------------------ SQL

  final static int K_SELECT = 1;
  final static int K_INSERT = 2;
  final static int K_UPDATE = 3;
  final static int K_DELETE = 4;
  final static int K_MERGE = 5;
  final static int K_DDL = 6;
  final static int K_OTHER = 7;

  /**
   * Polecenie SQL od biezacego tokenu (pierwszy trafia do kolumny base) do ";" (bez niego), ")" zamykajacego
   * nawias (gdy inParen; bez niego), "/" w osobnej linii albo pustej linii (polecenie najwyzszego poziomu).
   */
  private void sqlStatement(int base, boolean inParen, boolean top) {
    int saveCont = cont;
    Token f = la(0);
    int kind = K_OTHER;
    if (f != null && f.type == T_WORD) {
      if (f.is("select") || f.is("with")) {
        kind = K_SELECT;
      } else if (f.is("insert")) {
        kind = K_INSERT;
      } else if (f.is("update")) {
        kind = K_UPDATE;
      } else if (f.is("delete")) {
        kind = K_DELETE;
      } else if (f.is("merge")) {
        kind = K_MERGE;
      } else if (DDL.contains(f.lower)) {
        kind = K_DDL;
      }
    } else if (f != null && f.type == T_LPAREN) {
      kind = K_SELECT;
    }
    String clause = "";
    // rzeka wyrownana do pierwszego slowa polecenia: merge ma 5 liter, reszta (select/insert/update/delete) 6
    int river = kind == K_MERGE ? -1 : 0;
    int listCol = -1;
    int onCol = -1;
    boolean between = false;
    boolean first = true;
    boolean ddlTable = false;
    boolean sawParen = false;
    cont = base + o.indent;
    while (true) {
      Token t = la(0);
      if (t == null || t.type == T_SEMI || t.type == T_SLASH_LINE) {
        break;
      }
      if (t.type == T_RPAREN) {
        if (inParen) {
          break;
        }
        emit(next());
        continue;
      }
      if (top && !first && t.blankBefore) {
        break;
      }
      if (t.type == T_LPAREN) {
        if (kind == K_DDL && ddlTable && !sawParen) {
          columns(base);
        } else {
          paren();
        }
        sawParen = true;
        first = false;
        continue;
      }
      if (t.type == T_COMMA) {
        emit(next());
        if (o.breakLists && listCol >= 0 && (clause.equals("select") || clause.equals("from")
          || clause.equals("set") || clause.equals("with"))) {
          breakAt(listCol);
        }
        continue;
      }
      if (t.type != T_WORD) {
        emit(next());
        first = false;
        continue;
      }
      String w = t.lower;
      String n1 = laWord(1);
      String pw = prev != null && prev.type == T_WORD ? prev.lower : "";

      if (w.equals("case")) {
        caseExpr(false);
        first = false;
        continue;
      }
      if (kind == K_DDL || kind == K_OTHER) {
        if (kind == K_DDL && !sawParen && w.equals("table") && f.is("create")) {
          ddlTable = true;
        }
        // zapytanie w DDL: create view/table ... as select, explain plan for select (nie "grant select on")
        boolean query = (w.equals("select") || w.equals("with")) && (pw.equals("as") || pw.equals("for"));
        if (!query || first) {
          emit(next());
          first = false;
          continue;
        }
        kind = K_SELECT;
      }
      // --- klauzule (DML)
      if (w.equals("select")) {
        if (!first) {
          breakAt(base);
        }
        emit(next());
        while (laIs(0, "distinct") || laIs(0, "unique") || (laIs(0, "all") && !laIs(1, "from"))) {
          emit(next());
        }
        kind = kind == K_INSERT ? K_SELECT : kind;
        clause = "select";
        listCol = nextCol(true);
        cont = listCol;
        between = false;
      } else if (w.equals("with") && first) {
        emit(next());
        clause = "with";
        listCol = nextCol(true);
        cont = listCol;
      } else if (w.equals("from") && !pw.equals("delete")) {
        clauseWords(base + river, 1);
        clause = "from";
        listCol = nextCol(true);
        cont = listCol;
      } else if (w.equals("into") && !(pw.equals("insert") || pw.equals("merge") || pw.equals("all") || pw.equals("first"))) {
        clauseWords(base + river, 1);
        clause = "into";
        listCol = nextCol(true);
        cont = listCol;
      } else if (w.equals("into")) {
        emit(next());
        clause = "into";
      } else if (w.equals("bulk") && "collect".equals(n1)) {
        clauseWords(base + river, laIs(2, "into") ? 3 : 2);
        clause = "into";
        cont = nextCol(true);
      } else if ((w.equals("where") && !pw.equals("delete")) || w.equals("having")) {
        clauseWords(base + river, 1);
        clause = "where";
        cont = nextCol(true);
        between = false;
      } else if ((w.equals("group") || w.equals("order")) && ("by".equals(n1) || "siblings".equals(n1))) {
        clauseWords(base + river, "siblings".equals(n1) ? 3 : 2);
        clause = "order";
        cont = nextCol(true);
      } else if (w.equals("connect") && "by".equals(n1)) {
        clauseWords(base + river, laIs(2, "nocycle") ? 3 : 2);
        clause = "where";
        cont = nextCol(true);
      } else if (w.equals("start") && "with".equals(n1)) {
        clauseWords(base + river, 2);
        clause = "where";
        cont = nextCol(true);
      } else if (w.equals("union") || w.equals("intersect") || w.equals("minus") || w.equals("except")) {
        clauseWords(base + river, "all".equals(n1) || "distinct".equals(n1) ? 2 : 1);
        clause = "";
        listCol = -1;
        if (la(0) != null && la(0).type == T_LPAREN) {
          breakAt(base);
        }
      } else if ((w.equals("fetch") && ("first".equals(n1) || "next".equals(n1))) || w.equals("offset")
        || (w.equals("limit") && kind == K_SELECT)) {
        clauseWords(base + river, 1);
        clause = "";
      } else if (w.equals("for") && "update".equals(n1)) {
        clauseWords(base + river, 2);
        clause = "";
      } else if ((w.equals("returning") || w.equals("return")) && kind != K_SELECT) {
        clauseWords(base + river, 1);
        clause = "into";
        cont = nextCol(true);
      } else if (w.equals("values") && kind == K_INSERT) {
        clauseWords(base + river, 1);
        clause = "values";
      } else if (w.equals("set") && kind == K_UPDATE && !pw.equals("update")) {
        clauseWords(base + river, 1);
        clause = "set";
        listCol = nextCol(true);
        cont = listCol;
      } else if (w.equals("set") && pw.equals("update")) {
        emit(next());
        clause = "set";
        listCol = nextCol(true);
        cont = listCol;
      } else if (w.equals("using") && kind == K_MERGE && clause.equals("into")) {
        clauseWords(base + river, 1);
        clause = "using";
      } else if (w.equals("on") && clause.equals("join") && o.joinOnSameLine) {
        // join dept d on d.deptno = e.deptno - kolejne AND/OR wyrownane do prawej do konca ON
        onCol = nextCol(true);
        emit(next());
        clause = "on";
        cont = nextCol(true);
        between = false;
      } else if (w.equals("on") && (clause.equals("join") || clause.equals("using"))) {
        clauseWords(base + river, 1);
        clause = "where";
        cont = nextCol(true);
        between = false;
      } else if (w.equals("when") && kind == K_MERGE) {
        clauseWords(base + river, 1);
        while (la(0) != null && !laIs(0, "then") && la(0).type != T_SEMI) {
          emit(next());
        }
        if (laIs(0, "then")) {
          emit(next());
        }
        if (laIs(0, "update") || laIs(0, "insert") || laIs(0, "delete")) {
          breakAt(base + 2 * o.indent);
          emit(next());
        }
        clause = "merge-when";
        cont = base + 3 * o.indent;
      } else if (isJoin(w)) {
        int words = 1;
        while (la(words - 1) != null && !laIs(words - 1, "join") && !laIs(words - 1, "apply") && words < 4) {
          words++;
        }
        clauseWords(base + river, words);
        clause = "join";
        cont = nextCol(true);
      } else if ((w.equals("and") || w.equals("or")) && clause.equals("on") && !between) {
        breakAt(onCol + "on".length() - w.length());
        emit(next());
      } else if ((w.equals("and") || w.equals("or")) && clause.equals("where") && !between) {
        clauseWords(base + river, 1);
      } else if (w.equals("and") && between) {
        between = false;
        emit(next());
      } else {
        if (w.equals("between")) {
          between = true;
        }
        emit(next());
      }
      first = false;
    }
    cont = saveCont;
  }

  private boolean isJoin(String w) {
    if (w.equals("join")) {
      return true;
    }
    String n1 = laWord(1);
    if (n1 == null) {
      return false;
    }
    if (w.equals("inner")) {
      return n1.equals("join");
    }
    if (w.equals("left") || w.equals("right") || w.equals("full")) {
      return n1.equals("join") || n1.equals("outer");
    }
    if (w.equals("cross")) {
      return n1.equals("join") || n1.equals("apply");
    }
    if (w.equals("outer")) {
      return n1.equals("apply");
    }
    if (w.equals("natural")) {
      return n1.equals("join") || n1.equals("left") || n1.equals("right") || n1.equals("full") || n1.equals("inner");
    }
    return false;
  }

  /** Slowa klauzuli w nowej linii, pierwsze wyrownane do prawej do konca slowa SELECT */
  private void clauseWords(int base, int count) {
    // base zawiera juz przesuniecie rzeki (W - dlugosc pierwszego slowa polecenia)
    Token t = la(0);
    breakAt(base + Math.max(0, W - t.text.length()));
    for (int i = 0; i < count && la(0) != null; i++) {
      emit(next());
    }
  }

  /** Nawias: podzapytanie (od kolumny za nawiasem) albo wyrazenie w jednej linii */
  private void paren() {
    emit(next());
    Token f = la(0);
    if (f != null && (f.is("select") || f.is("with"))) {
      sqlStatement(nextCol(false), true, false);
    } else {
      expressionUntilClose();
    }
    if (la(0) != null && la(0).type == T_RPAREN) {
      emit(next());
    }
  }

  private void expressionUntilClose() {
    while (true) {
      Token t = la(0);
      if (t == null || t.type == T_RPAREN || t.type == T_SEMI || t.type == T_SLASH_LINE) {
        return;
      }
      if (t.type == T_LPAREN) {
        paren();
      } else if (t.is("case")) {
        caseExpr(true);
      } else {
        emit(next());
      }
    }
  }

  /** Lista kolumn CREATE TABLE: kazda w osobnej linii, nawias zamykajacy w kolumnie polecenia */
  private void columns(int base) {
    int saveCont = cont;
    emit(next());
    breakAt(base + o.indent);
    cont = base + 2 * o.indent;
    while (true) {
      Token t = la(0);
      if (t == null || t.type == T_SEMI || t.type == T_SLASH_LINE) {
        break;
      }
      if (t.type == T_RPAREN) {
        breakAt(base);
        emit(next());
        break;
      }
      if (t.type == T_COMMA) {
        emit(next());
        breakAt(base + o.indent);
      } else if (t.type == T_LPAREN) {
        paren();
      } else {
        emit(next());
      }
    }
    cont = saveCont;
  }

  /** CASE ... END; wieloliniowo: when/else wciete wzgledem case, end pod case */
  private void caseExpr(boolean inline) {
    int saveCont = cont;
    int ccol = nextCol(true);
    emit(next());
    if (!inline) {
      ccol = col - 4;
    }
    while (true) {
      Token t = la(0);
      if (t == null || t.type == T_SEMI || t.type == T_SLASH_LINE || t.type == T_RPAREN) {
        break;
      }
      if (!inline && (t.is("when") || t.is("else"))) {
        breakAt(ccol + o.indent);
        cont = ccol + 2 * o.indent;
        emit(next());
      } else if (t.is("end")) {
        if (!inline) {
          breakAt(ccol);
        }
        emit(next());
        break;
      } else if (t.is("case")) {
        caseExpr(inline);
      } else if (t.type == T_LPAREN) {
        paren();
      } else {
        emit(next());
      }
    }
    cont = saveCont;
  }

  // ---------------------------------------------------------------------------------------------------- PL/SQL

  /** CREATE PROCEDURE/FUNCTION/PACKAGE [BODY]/TRIGGER/TYPE BODY, DECLARE, BEGIN */
  private void plsqlUnit() {
    if (laIs(0, "declare") || laIs(0, "begin")) {
      block(0);
      return;
    }
    boolean trigger = false;
    boolean pkg = false;
    for (int k = 1; k < 8; k++) {
      String x = laWord(k);
      if ("trigger".equals(x)) {
        trigger = true;
        break;
      }
      if ("package".equals(x) || "type".equals(x)) {
        pkg = true;
        break;
      }
      if ("procedure".equals(x) || "function".equals(x)) {
        break;
      }
    }
    int saveCont = cont;
    cont = o.indent;
    if (trigger) {
      boolean timing = false;
      while (la(0) != null && !laIs(0, "declare") && !laIs(0, "begin") && !laIs(0, "compound") && la(0).type != T_SEMI) {
        Token t = la(0);
        if (!timing && (t.is("before") || t.is("after") || t.is("instead"))) {
          timing = true;
          breakAt(o.indent);
        } else if ((t.is("for") && laIs(1, "each")) || t.is("when") || t.is("referencing") || t.is("follows")
          || t.is("precedes")) {
          breakAt(o.indent);
        }
        if (t.type == T_LPAREN) {
          paren();
        } else {
          emit(next());
        }
      }
      cont = saveCont;
      if (laIs(0, "compound")) {
        emit(next());
        if (laIs(0, "trigger")) {
          emit(next());
        }
        declarations(o.indent);
        unitEnd(0);
      } else {
        block(0);
      }
      return;
    }
    header();
    cont = saveCont;
    if (laIs(0, "is") || laIs(0, "as")) {
      emit(next());
      if (laIs(0, "language") || laIs(0, "external")) {
        simpleStatement(o.indent);
        return;
      }
      declarations(o.indent);
      if (laIs(0, "begin")) {
        body(0);
      } else if (pkg) {
        unitEnd(0);
      } else {
        body(0);
      }
    } else if (la(0) != null && la(0).type == T_SEMI) {
      emit(next());
    }
  }

  /** Naglowek podprogramu do IS/AS albo ";" (bez nich) */
  private void header() {
    while (true) {
      Token t = la(0);
      if (t == null || t.type == T_SEMI || t.is("is") || t.type == T_SLASH_LINE) {
        return;
      }
      // "return self as result" (konstruktor typu) - to jeszcze naglowek
      if (t.is("as") && !laIs(1, "result")) {
        return;
      }
      if (t.type == T_LPAREN) {
        paren();
      } else {
        emit(next());
      }
    }
  }

  /** END [nazwa]; w kolumnie level */
  private void unitEnd(int level) {
    if (laIs(0, "end")) {
      breakAt(level);
      emit(next());
      while (la(0) != null && la(0).type != T_SEMI && la(0).type != T_SLASH_LINE && !laIs(0, "end")
        && !la(0).blankBefore) {
        emit(next());
      }
      if (la(0) != null && la(0).type == T_SEMI) {
        emit(next());
      }
    }
  }

  /** [DECLARE deklaracje] BEGIN ... [EXCEPTION ...] END; - kolumna level */
  private void block(int level) {
    if (laIs(0, "declare")) {
      breakAt(level);
      emit(next());
      declarations(level + o.indent);
    }
    body(level);
  }

  private void body(int level) {
    if (laIs(0, "begin")) {
      breakAt(level);
      emit(next());
    }
    statements(level + o.indent);
    if (laIs(0, "exception")) {
      breakAt(level);
      emit(next());
      while (laIs(0, "when")) {
        breakAt(level + o.indent);
        emit(next());
        untilWord("then", level + 2 * o.indent);
        statements(level + 2 * o.indent);
      }
    }
    unitEnd(level);
  }

  /** Deklaracje do BEGIN albo END (bez nich) */
  private void declarations(int indent) {
    while (true) {
      Token t = la(0);
      if (t == null || t.is("begin") || t.is("end") || t.type == T_SLASH_LINE) {
        return;
      }
      if (t.type == T_SEMI) {
        emit(next());
        continue;
      }
      breakAt(indent);
      if (isSubprogram()) {
        subprogram(indent);
      } else {
        simpleStatement(indent);
      }
    }
  }

  private boolean isSubprogram() {
    for (int k = 0; k < 6; k++) {
      String w = laWord(k);
      if (w == null) {
        return false;
      }
      if (w.equals("procedure") || w.equals("function")) {
        return true;
      }
      if (k == 0 && (w.equals("before") || w.equals("after") || w.equals("instead"))) {
        return true; // punkt wyzwalacza zlozonego
      }
      if (!(w.equals("member") || w.equals("static") || w.equals("constructor") || w.equals("map")
        || w.equals("order") || w.equals("overriding") || w.equals("final") || w.equals("not")
        || w.equals("instantiable"))) {
        return false;
      }
    }
    return false;
  }

  /** Podprogram w pakiecie/deklaracjach: naglowek, ";" (deklaracja) albo IS deklaracje BEGIN ... END; */
  private void subprogram(int indent) {
    int saveCont = cont;
    cont = indent + 2 * o.indent;
    header();
    cont = saveCont;
    if (laIs(0, "is") || laIs(0, "as")) {
      emit(next());
      if (laIs(0, "language") || laIs(0, "external")) {
        simpleStatement(indent + o.indent);
        return;
      }
      declarations(indent + o.indent);
      body(indent);
    } else if (la(0) != null && la(0).type == T_SEMI) {
      emit(next());
    }
  }

  /** Instrukcje do END/EXCEPTION/ELSIF/ELSE/WHEN (bez nich) */
  private void statements(int indent) {
    while (true) {
      Token t = la(0);
      if (t == null || t.type == T_SLASH_LINE) {
        return;
      }
      if (t.is("end") || t.is("exception") || t.is("elsif") || t.is("else") || t.is("when")) {
        return;
      }
      if (t.type == T_SEMI) {
        emit(next());
        continue;
      }
      int before = pos;
      breakAt(indent);
      statement(indent);
      if (pos == before) {
        emit(next());
      }
    }
  }

  private void statement(int indent) {
    Token t = la(0);
    String w = t.type == T_WORD ? t.lower : "";
    if (t.type == T_OP && t.text.equals("<<")) {
      while (la(0) != null && !(la(0).type == T_OP && la(0).text.equals(">>"))) {
        emit(next());
      }
      emit(next());
      needNewline = true;
      return;
    }
    if (w.equals("declare") || w.equals("begin")) {
      block(indent);
      return;
    }
    if (w.equals("if")) {
      emit(next());
      untilWord("then", indent + 2 * o.indent);
      statements(indent + o.indent);
      while (laIs(0, "elsif") || laIs(0, "else")) {
        breakAt(indent);
        boolean elsif = laIs(0, "elsif");
        emit(next());
        if (elsif) {
          untilWord("then", indent + 2 * o.indent);
        }
        statements(indent + o.indent);
      }
      endOf(indent);
      return;
    }
    if (w.equals("loop") || w.equals("while") || (w.equals("for") && !laIs(1, "update"))) {
      untilWord("loop", indent + 2 * o.indent);
      statements(indent + o.indent);
      endOf(indent);
      return;
    }
    if (w.equals("forall")) {
      int saveCont = cont;
      cont = indent + 2 * o.indent;
      while (la(0) != null && la(0).type != T_SEMI && !isDmlStart(la(0))) {
        if (la(0).type == T_LPAREN) {
          paren();
        } else {
          emit(next());
        }
      }
      cont = saveCont;
      if (la(0) != null && la(0).type != T_SEMI) {
        breakAt(indent + o.indent);
        if (laIs(0, "execute")) {
          simpleStatement(indent + o.indent);
          return;
        }
        sqlStatement(indent + o.indent, false, false);
      }
      semi();
      return;
    }
    if (w.equals("case")) {
      emit(next());
      while (la(0) != null && !laIs(0, "when") && la(0).type != T_SEMI) {
        emit(next());
      }
      while (laIs(0, "when") || laIs(0, "else")) {
        breakAt(indent + o.indent);
        boolean when = laIs(0, "when");
        emit(next());
        if (when) {
          untilWord("then", indent + 3 * o.indent);
        }
        statements(indent + 2 * o.indent);
      }
      endOf(indent);
      return;
    }
    if (isDmlStart(t)) {
      sqlStatement(indent, false, false);
      semi();
      return;
    }
    simpleStatement(indent);
  }

  private static boolean isDmlStart(Token t) {
    return t.is("select") || t.is("insert") || t.is("update") || t.is("delete") || t.is("merge") || t.is("with");
  }

  /** END IF/LOOP/CASE [etykieta]; w kolumnie indent */
  private void endOf(int indent) {
    if (laIs(0, "end")) {
      breakAt(indent);
      emit(next());
      while (la(0) != null && la(0).type == T_WORD && !laIs(0, "end") && !la(0).blankBefore) {
        emit(next());
      }
      semi();
    }
  }

  private void semi() {
    if (la(0) != null && la(0).type == T_SEMI) {
      emit(next());
    }
  }

  /** Tokeny w jednej linii do slowa (wlacznie), nawiasy jako wyrazenia/podzapytania */
  private void untilWord(String word, int contIndent) {
    int saveCont = cont;
    cont = contIndent;
    while (true) {
      Token t = la(0);
      if (t == null || t.type == T_SEMI || t.type == T_SLASH_LINE) {
        break;
      }
      if (t.is(word)) {
        emit(next());
        break;
      }
      if (t.type == T_LPAREN) {
        paren();
      } else if (t.is("case")) {
        caseExpr(true);
      } else {
        emit(next());
      }
    }
    cont = saveCont;
  }

  /** Instrukcja do ";" (wlacznie); SELECT w srodku (cursor ... is, open ... for) od nowej linii */
  private void simpleStatement(int indent) {
    int saveCont = cont;
    cont = indent + o.indent;
    while (true) {
      Token t = la(0);
      if (t == null || t.type == T_SLASH_LINE) {
        break;
      }
      if (t.type == T_SEMI) {
        emit(next());
        break;
      }
      if (t.is("end") || t.is("begin") || t.is("exception") || t.is("elsif")) {
        break;
      }
      if (t.type == T_LPAREN) {
        paren();
      } else if (t.is("case")) {
        caseExpr(false);
      } else if ((t.is("select") || t.is("with")) && prev != null) {
        breakAt(indent + o.indent);
        sqlStatement(indent + o.indent, false, false);
      } else {
        emit(next());
      }
    }
    cont = saveCont;
  }

}

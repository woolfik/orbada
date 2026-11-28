package pl.mpak.usedb.script;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.sql.CallableStatement;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.EventObject;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.swing.event.EventListenerList;

import pl.mpak.usedb.Messages;
import pl.mpak.usedb.core.Command;
import pl.mpak.usedb.core.Database;
import pl.mpak.usedb.core.Query;
import pl.mpak.usedb.util.SQLUtil;
import pl.mpak.util.Assert;
import pl.mpak.util.array.StringList;
import pl.mpak.util.task.Task;
import pl.mpak.util.task.TaskExecutor;

public class SQLScript {

  private Database database;
  private long scriptTime = 0;
  private long errorCount = 0;

  enum ListenerEvent {
    BEFORE_SCRIPT,
    AFTER_SCRIPT,
    BEFORE_COMMAND,
    AFTER_COMMAND,
    BEFORE_QUERY,
    AFTER_QUERY,
    ERROR_OCCURED
  }
  private EventListenerList scriptListenerList = new EventListenerList();

  // ORBADA (I27): tryb SQL*Plus
  private final static int MAX_DEPTH = 20;
  private final static SqlPlusHost NULL_HOST = new SqlPlusHost() {
    public String askValue(String name, String prompt, String defaultValue, boolean hide) {
      return null;
    }
    public void print(String text) {
    }
    public void error(String text) {
    }
    public void spool(File file, boolean append) {
    }
  };
  private boolean sqlPlus = false;
  private SqlPlusHost host;
  private File baseDir;
  private final Map<String, String> defines = new LinkedHashMap<String, String>();
  private final Set<String> reported = new HashSet<String>();
  private boolean oracle;
  private boolean defineOn;
  private char defineChar;
  private char concatChar;
  private boolean stopOnError;
  private boolean rollbackOnStop;
  private boolean stopRequested;
  private boolean serverOutput;
  private boolean spooling;
  private String[] lastPlsql;
  
  public SQLScript() {
  }

  public SQLScript(Database database) {
    this.database = database;
  }
  
  public void addScriptListener(ScriptListener listener) {
    synchronized (scriptListenerList) {
      scriptListenerList.add(ScriptListener.class, listener);
    }
  }
  
  public void removeScriptListener(ScriptListener listener) {
    synchronized (scriptListenerList) {
      scriptListenerList.remove(ScriptListener.class, listener);
    }
  }
  
  public boolean fireScriptListener(ListenerEvent event, Object object, String sqlText) {
    synchronized (scriptListenerList) {
      ScriptListener[] listeners = scriptListenerList.getListeners(ScriptListener.class);
      for (int i=0; i<listeners.length; i++) {
        switch (event) {
          case BEFORE_SCRIPT: 
            listeners[i].beforeScript(new EventObject(object));
            break;
          case AFTER_SCRIPT: 
            listeners[i].afterScript(new EventObject(object));
            break;
          case BEFORE_COMMAND: 
            listeners[i].beforeCommand(new EventObject(object));
            break;
          case AFTER_COMMAND: 
            listeners[i].afterCommand(new EventObject(object));
            break;
          case BEFORE_QUERY: 
            listeners[i].beforeQuery(new EventObject(object));
            break;
          case AFTER_QUERY: 
            listeners[i].afterQuery(new EventObject(object));
            break;
          case ERROR_OCCURED: 
            return listeners[i].errorOccured(new ErrorScriptEventObject(object, sqlText));
        }
      }
      return false;
    }  
  }
  
  private boolean executeCmd(StringList cmd) {
    String sql = cmd.getText();
    if (sql.length() > 0 && sql.charAt(sql.length() -1) == ';') {
      sql = sql.substring(0, sql.length() -1);
    }
    if (SQLUtil.isSelect(sql)) {
      Query query = database.createQuery();
      try {
        query.setParamCheck(false);
        query.setSqlText(sql);
        fireScriptListener(ListenerEvent.BEFORE_QUERY, query, null);
        query.open();
        fireScriptListener(ListenerEvent.AFTER_QUERY, query, null);
      }
      catch(Exception ex) {
        errorCount++;
        if (fireScriptListener(ListenerEvent.ERROR_OCCURED, ex, sql)) {
          cmd.clear();
          return false;
        }
      }
      finally {
        query.close();
      }
    }
    else {
      Command command = database.createCommand();
      try {
        command.setParamCheck(false);
        command.setSqlText(cmd.getText());
        fireScriptListener(ListenerEvent.BEFORE_COMMAND, command, null);
        command.execute();
        fireScriptListener(ListenerEvent.AFTER_COMMAND, command, null);
      }
      catch(Exception ex) {
        errorCount++;
        if (fireScriptListener(ListenerEvent.ERROR_OCCURED, ex, cmd.getText())) {
          cmd.clear();
          return false;
        }
      }
    }
    cmd.clear();
    return true;
  }
  
  /**
   * <p>Wykonywanie skryptu mo¿e zostaæ przerwane jeœli wykonywane jest przez pl.mpak.util.task.Task.setCancel(true)
   * @param reader
   * @throws IOException
   */
  public void execute(BufferedReader reader) throws IOException {
    try {
      Assert.notNull(database);
      Assert.notNull(reader);
      
      errorCount = 0;
      scriptTime = System.nanoTime();
      fireScriptListener(ListenerEvent.BEFORE_SCRIPT, this, null);
      if (sqlPlus) {
        startSqlPlus();
        try {
          runSqlPlus(reader, null, 0);
        }
        finally {
          endSqlPlus();
        }
      }
      else {
        StringList cmd = new StringList();
        String line;
        while ((line = reader.readLine()) != null) {
          if (line.trim().length() == 1 && line.trim().charAt(0) == '/') {
            if (!executeCmd(cmd)) {
              break;
            }
          }
          else if (line.length() > 0 && line.charAt(line.length() -1) == ';') {
            cmd.add(line);
            if (SQLUtil.isSelect(cmd.getText()) || SQLUtil.isDml(cmd.getText())) {
              if (!executeCmd(cmd)) {
                break;
              }
            }
          }
          else {
            cmd.add(line);
          }
          if (Thread.currentThread() instanceof TaskExecutor) {
            Task task = ((TaskExecutor)Thread.currentThread()).getCurrentTask();
            if (task != null && task.isCanceled()) {
              break;
            }
          }
        }
        if (cmd.size() > 0) {
          executeCmd(cmd);
        }
      }
      scriptTime = System.nanoTime() - scriptTime;
      fireScriptListener(ListenerEvent.AFTER_SCRIPT, this, null);
    }
    finally {
      reader.close();
    }
  }
  
  // ------------------------------------------------------------------------------------- ORBADA (I27): SQL*Plus

  /**
   * Tryb SQL*Plus: polecenia SET/DEFINE/ACCEPT/PROMPT/SPOOL/@plik/WHENEVER/EXEC/SHOW ERRORS, zmienne &amp;x,
   * ";" na koncu linii konczy polecenie SQL, "/" - blok PL/SQL. Domyslnie wylaczony.
   */
  public void setSqlPlus(boolean sqlPlus) {
    this.sqlPlus = sqlPlus;
  }

  public boolean isSqlPlus() {
    return sqlPlus;
  }

  public void setSqlPlusHost(SqlPlusHost host) {
    this.host = host;
  }

  /** Katalog dla @plik i SPOOL ze sciezka wzgledna (zwykle katalog pliku z edytora); null - katalog biezacy */
  public void setBaseDir(File baseDir) {
    this.baseDir = baseDir;
  }

  /** Zmienne DEFINE (nazwy wielkimi literami); zostaja miedzy kolejnymi wykonaniami tego obiektu */
  public Map<String, String> getDefines() {
    return defines;
  }

  private SqlPlusHost host() {
    return host != null ? host : NULL_HOST;
  }

  private static String msg(String key, Object... args) {
    String text = Messages.getString(key);
    return args.length == 0 ? text : MessageFormat.format(text, args);
  }

  private void startSqlPlus() {
    defineOn = true;
    defineChar = '&';
    concatChar = '.';
    stopOnError = false;
    rollbackOnStop = false;
    stopRequested = false;
    serverOutput = false;
    spooling = false;
    lastPlsql = null;
    reported.clear();
    oracle = false;
    try {
      DatabaseMetaData md = database.getMetaData();
      String product = md == null ? null : md.getDatabaseProductName();
      oracle = product != null && product.toLowerCase(Locale.ROOT).indexOf("oracle") >= 0;
    } catch (Exception ex) {
      // nie Oracle: bez DBMS_OUTPUT i bledow kompilacji
    }
  }

  private void endSqlPlus() {
    if (spooling) {
      spooling = false;
      try {
        host().spool(null, false);
      } catch (IOException ex) {
        host().error(msg("SQLScript.sqlplus-spool-error", ex.getMessage()));
      }
    }
  }

  private boolean isCanceled() {
    if (Thread.currentThread() instanceof TaskExecutor) {
      Task task = ((TaskExecutor)Thread.currentThread()).getCurrentTask();
      return task != null && task.isCanceled();
    }
    return false;
  }

  private String substitute(String line) {
    if (!defineOn) {
      return line;
    }
    return SqlPlus.substitute(line, defineChar, concatChar, defines, new SqlPlus.Asker() {
      public String ask(String name) {
        return host().askValue(name, null, null, false);
      }
    });
  }

  private static String join(List<String> lines) {
    StringBuilder sb = new StringBuilder();
    for (String l : lines) {
      if (sb.length() > 0) {
        sb.append('\n');
      }
      sb.append(l);
    }
    return sb.toString();
  }

  /**
   * Wykonuje skrypt (albo plik z @plik) w trybie SQL*Plus.
   * @return false - przerwanie calego skryptu (EXIT, WHENEVER SQLERROR EXIT, anulowanie, przerwane pytanie)
   */
  private boolean runSqlPlus(BufferedReader reader, File file, int depth) throws IOException {
    List<String> cmd = new ArrayList<String>();
    Boolean plsql = null;
    String line;
    while ((line = reader.readLine()) != null) {
      if (isCanceled()) {
        return false;
      }
      if (cmd.isEmpty()) {
        String t = line.trim();
        if (t.length() == 0 || t.startsWith("--") || t.equals("/") || t.equals(".")) {
          continue;
        }
        if (t.startsWith("/*")) {
          line = leadingComment(reader, line, cmd);
          if (line == null) {
            continue;
          }
        }
      }
      if (cmd.isEmpty()) {
        if ("REMARK".equals(SqlPlus.command(line))) {
          continue;
        }
        String s = substitute(line);
        if (s == null) {
          return false;
        }
        String name = SqlPlus.command(s);
        if (name != null) {
          // "-" na koncu linii: polecenie SQL*Plus ciagnie sie w nastepnej
          while (s.endsWith(" -")) {
            String next = reader.readLine();
            if (next == null) {
              break;
            }
            String ns = substitute(next);
            if (ns == null) {
              return false;
            }
            s = s.substring(0, s.length() - 1) + ns;
          }
          if (!sqlPlusCommand(name, s, file, depth)) {
            return false;
          }
          continue;
        }
        line = s;
      } else {
        line = substitute(line);
        if (line == null) {
          return false;
        }
      }
      String t = line.trim();
      if (t.equals("/")) {
        String sql = join(cmd);
        boolean pl = plsql != null ? plsql.booleanValue() : SqlPlus.isPlsql(sql);
        cmd.clear();
        plsql = null;
        if (!runStatement(pl ? sql : SqlPlus.stripSemicolon(sql), pl)) {
          return false;
        }
        continue;
      }
      cmd.add(line);
      if (plsql == null) {
        plsql = SqlPlus.plsqlDecided(join(cmd));
      }
      if (t.endsWith(";") && !(plsql != null ? plsql.booleanValue() : SqlPlus.isPlsql(join(cmd)))) {
        String sql = SqlPlus.stripSemicolon(join(cmd));
        cmd.clear();
        plsql = null;
        if (!runStatement(sql, false)) {
          return false;
        }
      }
    }
    if (!cmd.isEmpty()) {
      String sql = join(cmd);
      boolean pl = SqlPlus.isPlsql(sql);
      return runStatement(pl ? sql : SqlPlus.stripSemicolon(sql), pl);
    }
    return true;
  }

  /**
   * Komentarz blokowy na poczatku polecenia: null - caly pominiety (nic za nim w linii konczacej); w przeciwnym
   * razie jego wczesniejsze linie trafiaja do cmd, a zwracana jest linia z koncem komentarza.
   */
  private String leadingComment(BufferedReader reader, String line, List<String> cmd) throws IOException {
    List<String> lines = new ArrayList<String>();
    String l = line;
    int from = line.indexOf("/*") + 2;
    int end;
    while ((end = l.indexOf("*/", from)) < 0) {
      lines.add(l);
      l = reader.readLine();
      if (l == null) {
        return null;
      }
      from = 0;
    }
    if (l.substring(end + 2).trim().length() == 0) {
      return null;
    }
    cmd.addAll(lines);
    return l;
  }

  /** @return false - przerwanie skryptu */
  private boolean runStatement(String sql, boolean plsql) {
    if (sql.trim().length() == 0) {
      return true;
    }
    boolean ok = executeSql(sql);
    if (ok && plsql && oracle) {
      checkCompilation(sql);
    }
    if (serverOutput && oracle) {
      printServerOutput();
    }
    if (!ok && stopRequested) {
      return false;
    }
    if (!ok && stopOnError) {
      host().error(msg("SQLScript.sqlplus-whenever-stop"));
      if (rollbackOnStop) {
        executeInternal("rollback");
      }
      return false;
    }
    return true;
  }

  /** @return false - blad (stopRequested - sluchacz zadal przerwania) */
  private boolean executeSql(String sql) {
    if (SQLUtil.isSelect(sql)) {
      Query query = database.createQuery();
      try {
        query.setParamCheck(false);
        query.setSqlText(sql);
        fireScriptListener(ListenerEvent.BEFORE_QUERY, query, null);
        query.open();
        fireScriptListener(ListenerEvent.AFTER_QUERY, query, null);
        return true;
      }
      catch (Exception ex) {
        errorCount++;
        if (fireScriptListener(ListenerEvent.ERROR_OCCURED, ex, sql)) {
          stopRequested = true;
        }
        return false;
      }
      finally {
        query.close();
      }
    }
    Command command = database.createCommand();
    try {
      command.setParamCheck(false);
      command.setSqlText(sql);
      fireScriptListener(ListenerEvent.BEFORE_COMMAND, command, null);
      command.execute();
      fireScriptListener(ListenerEvent.AFTER_COMMAND, command, null);
      return true;
    }
    catch (Exception ex) {
      errorCount++;
      if (fireScriptListener(ListenerEvent.ERROR_OCCURED, ex, sql)) {
        stopRequested = true;
      }
      return false;
    }
  }

  /** Polecenie pomocnicze (DBMS_OUTPUT, ROLLBACK) bez zdarzen skryptu */
  private void executeInternal(String sql) {
    try {
      Statement st = database.getConnection().createStatement();
      try {
        st.execute(sql);
      } finally {
        st.close();
      }
    } catch (SQLException ex) {
      host().error(ex.getMessage());
    }
  }

  /** @return false - przerwanie skryptu */
  private boolean sqlPlusCommand(String name, String line, File file, int depth) throws IOException {
    String args = SqlPlus.args(line);
    if (name.equals("PROMPT")) {
      host().print(args);
    } else if (name.equals("DEFINE")) {
      define(args);
    } else if (name.equals("UNDEFINE")) {
      for (String v : SqlPlus.tokens(SqlPlus.stripSemicolon(args))) {
        defines.remove(v.toUpperCase(Locale.ROOT));
      }
    } else if (name.equals("SET")) {
      set(args);
    } else if (name.equals("SPOOL")) {
      spool(args);
    } else if (name.equals("@") || name.equals("@@") || name.equals("START")) {
      return include(args, name.equals("@@"), file, depth);
    } else if (name.equals("WHENEVER")) {
      whenever(args);
    } else if (name.equals("EXIT") || name.equals("QUIT")) {
      host().print(msg("SQLScript.sqlplus-exit"));
      return false;
    } else if (name.equals("EXECUTE")) {
      String body = SqlPlus.stripSemicolon(args);
      if (body.length() > 0) {
        return runStatement("begin\n" + body + ";\nend;", true);
      }
    } else if (name.equals("ACCEPT")) {
      SqlPlus.Accept a = SqlPlus.parseAccept(args);
      if (a != null) {
        String v = host().askValue(a.name, a.prompt, a.defaultValue, a.hide);
        if (v == null) {
          return false;
        }
        if (v.length() == 0 && a.defaultValue != null) {
          v = a.defaultValue;
        }
        defines.put(a.name.toUpperCase(Locale.ROOT), v);
      }
    } else if (name.equals("SHOW") && SqlPlus.tokens(args).size() > 0 && SqlPlus.abbr(SqlPlus.tokens(args).get(0), "ERRORS", 3)) {
      String a = args.trim();
      int sp = 0;
      while (sp < a.length() && !Character.isWhitespace(a.charAt(sp))) {
        sp++;
      }
      showErrors(a.substring(sp).trim());
    } else if (name.equals("HOST")) {
      host().error(msg("SQLScript.sqlplus-host"));
    } else if (reported.add(name)) {
      host().print(msg("SQLScript.sqlplus-ignored", name));
    }
    return true;
  }

  private static String showDefine(String name, String value) {
    return "DEFINE " + name + " = \"" + value + "\" (CHAR)";
  }

  private void define(String args) {
    String[] d = SqlPlus.parseDefine(args);
    if (d == null) {
      StringBuilder sb = new StringBuilder();
      for (Map.Entry<String, String> e : defines.entrySet()) {
        sb.append(sb.length() > 0 ? "\n" : "").append(showDefine(e.getKey(), e.getValue()));
      }
      if (sb.length() > 0) {
        host().print(sb.toString());
      }
      return;
    }
    String key = d[0].toUpperCase(Locale.ROOT);
    if (key.length() == 0) {
      return;
    }
    if (d[1] == null) {
      String v = defines.get(key);
      host().print(v == null ? msg("SQLScript.sqlplus-undefined", d[0]) : showDefine(key, v));
    } else {
      defines.put(key, d[1]);
    }
  }

  private void set(String args) {
    List<String> t = SqlPlus.tokens(SqlPlus.stripSemicolon(args));
    for (int i = 0; i + 1 < t.size(); i += 2) {
      String o = t.get(i);
      String v = t.get(i + 1);
      String uv = v.toUpperCase(Locale.ROOT);
      if (SqlPlus.abbr(o, "DEFINE", 3) || SqlPlus.abbr(o, "SCAN", 4)) {
        if (uv.equals("ON")) {
          defineOn = true;
          defineChar = '&';
        } else if (uv.equals("OFF")) {
          defineOn = false;
        } else if (v.length() == 1) {
          defineOn = true;
          defineChar = v.charAt(0);
        }
      } else if (SqlPlus.abbr(o, "CONCAT", 3)) {
        if (uv.equals("ON")) {
          concatChar = '.';
        } else if (uv.equals("OFF")) {
          concatChar = 0;
        } else if (v.length() == 1) {
          concatChar = v.charAt(0);
        }
      } else if (SqlPlus.abbr(o, "SERVEROUTPUT", 9)) {
        if (uv.equals("ON") || uv.equals("OFF")) {
          serverOutput = uv.equals("ON");
          if (oracle) {
            executeInternal(serverOutput ? "begin dbms_output.enable(null); end;" : "begin dbms_output.disable; end;");
          }
        }
        // dalsze opcje SERVEROUTPUT (SIZE, FORMAT) - bez znaczenia
        break;
      }
    }
  }

  private File resolve(String name, File current, boolean relativeToCurrent) {
    File f = new File(name);
    if (f.isAbsolute()) {
      return f;
    }
    File dir = relativeToCurrent && current != null ? current.getParentFile() : baseDir;
    File r = dir == null ? f.getAbsoluteFile() : new File(dir, name);
    if (!r.exists() && current != null && current.getParentFile() != null) {
      // @plik w zagniezdzonym skrypcie: takze katalog tego skryptu
      File alt = new File(current.getParentFile(), name);
      if (alt.exists()) {
        return alt;
      }
    }
    return r;
  }

  private void spool(String args) {
    SqlPlus.Spool s = SqlPlus.parseSpool(args);
    try {
      if (s.file == null) {
        if (spooling) {
          spooling = false;
          host().spool(null, false);
        }
      } else {
        host().spool(resolve(s.file, null, false), s.append);
        spooling = true;
      }
    } catch (IOException ex) {
      host().error(msg("SQLScript.sqlplus-spool-error", ex.getMessage()));
    }
  }

  private boolean include(String args, boolean relative, File current, int depth) throws IOException {
    SqlPlus.Include inc = SqlPlus.parseInclude(args);
    if (inc == null) {
      errorCount++;
      host().error(msg("SQLScript.sqlplus-no-file"));
      return true;
    }
    if (depth >= MAX_DEPTH) {
      errorCount++;
      host().error(msg("SQLScript.sqlplus-depth", Integer.toString(MAX_DEPTH)));
      return false;
    }
    File f = resolve(inc.file, current, relative);
    if (!f.isFile()) {
      errorCount++;
      host().error(msg("SQLScript.sqlplus-file-not-found", f.getPath()));
      return true;
    }
    for (int i = 0; i < inc.params.size(); i++) {
      defines.put(String.valueOf(i + 1), inc.params.get(i));
    }
    BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f)));
    try {
      return runSqlPlus(r, f, depth + 1);
    } finally {
      r.close();
    }
  }

  private void whenever(String args) {
    List<String> t = SqlPlus.tokens(SqlPlus.stripSemicolon(args));
    if (t.size() >= 2 && t.get(0).equalsIgnoreCase("SQLERROR")) {
      stopOnError = t.get(1).equalsIgnoreCase("EXIT");
      rollbackOnStop = false;
      for (int i = 2; i < t.size(); i++) {
        if (SqlPlus.abbr(t.get(i), "ROLLBACK", 4)) {
          rollbackOnStop = stopOnError;
        }
      }
    }
  }

  /** Po utworzeniu procedury/pakietu/...: ostrzezenie, gdy skompilowano z bledami (jak SQL*Plus) */
  private void checkCompilation(String sql) {
    String[] obj = SqlPlus.plsqlObject(sql);
    if (obj == null) {
      return;
    }
    lastPlsql = obj;
    try {
      int count = plsqlErrors(obj).size();
      if (count > 0) {
        errorCount++;
        host().error(msg("SQLScript.sqlplus-compile-errors", obj[0], objectName(obj), Integer.toString(count)));
      }
    } catch (SQLException ex) {
      // brak dostepu do ALL_ERRORS - bez ostrzezenia
    }
  }

  private static String objectName(String[] obj) {
    return obj[1] == null ? obj[2] : obj[1] + "." + obj[2];
  }

  /** Bledy kompilacji obiektu: {linia/kolumna, tekst} */
  private List<String[]> plsqlErrors(String[] obj) throws SQLException {
    String sql = "select line, position, text from all_errors where owner = "
      + (obj[1] == null ? "sys_context('USERENV', 'CURRENT_SCHEMA')" : "?")
      + " and name = ? and type = ? order by sequence";
    List<String[]> r = new ArrayList<String[]>();
    PreparedStatement ps = database.getConnection().prepareStatement(sql);
    try {
      int i = 1;
      if (obj[1] != null) {
        ps.setString(i++, obj[1]);
      }
      ps.setString(i++, obj[2]);
      ps.setString(i, obj[0]);
      ResultSet rs = ps.executeQuery();
      while (rs.next()) {
        r.add(new String[] {rs.getString(1) + "/" + rs.getString(2), rs.getString(3)});
      }
      rs.close();
    } finally {
      ps.close();
    }
    return r;
  }

  /** SHOW ERRORS [typ [wlasciciel.]nazwa] - bez argumentow ostatnio tworzony obiekt PL/SQL */
  private void showErrors(String args) {
    String[] obj = lastPlsql;
    // tokeny SQL: nazwy bez cudzyslowu wielkimi literami, "Nazwa" z zachowaniem wielkosci liter, "." osobno
    List<String> t = SqlPlus.tokens(SqlPlus.stripSemicolon(args), 10, true);
    if (!t.isEmpty()) {
      String type = t.get(0);
      int k = 1;
      if (k < t.size() && t.get(k).equals("BODY")) {
        type = type + " BODY";
        k++;
      }
      if (k < t.size()) {
        String owner = null;
        String n = t.get(k);
        if (k + 2 < t.size() && t.get(k + 1).equals(".")) {
          owner = n;
          n = t.get(k + 2);
        }
        obj = new String[] {type, owner == null ? null : SqlPlus.unquote(owner), SqlPlus.unquote(n)};
      }
    }
    if (obj == null || !oracle) {
      host().print(msg("SQLScript.sqlplus-show-errors-none"));
      return;
    }
    try {
      List<String[]> errors = plsqlErrors(obj);
      if (errors.isEmpty()) {
        host().print(msg("SQLScript.sqlplus-no-errors", obj[0], objectName(obj)));
        return;
      }
      StringBuilder sb = new StringBuilder();
      sb.append(msg("SQLScript.sqlplus-errors-for", obj[0], objectName(obj))).append('\n');
      sb.append("LINE/COL ERROR\n-------- --------------------------------------------------------------\n");
      for (String[] e : errors) {
        StringBuilder pos = new StringBuilder(e[0]);
        while (pos.length() < 8) {
          pos.append(' ');
        }
        String text = e[1] == null ? "" : e[1].trim().replace("\n", "\n         ");
        sb.append(pos).append(' ').append(text).append('\n');
      }
      host().error(sb.toString());
    } catch (SQLException ex) {
      host().error(ex.getMessage());
    }
  }

  private void printServerOutput() {
    try {
      CallableStatement cs = database.getConnection().prepareCall("begin dbms_output.get_line(?, ?); end;");
      try {
        cs.registerOutParameter(1, Types.VARCHAR);
        cs.registerOutParameter(2, Types.INTEGER);
        StringBuilder sb = new StringBuilder();
        while (true) {
          cs.execute();
          if (cs.getInt(2) != 0) {
            break;
          }
          String l = cs.getString(1);
          sb.append(l == null ? "" : l).append('\n');
        }
        if (sb.length() > 0) {
          host().print(sb.substring(0, sb.length() - 1));
        }
      } finally {
        cs.close();
      }
    } catch (SQLException ex) {
      serverOutput = false;
      host().error(ex.getMessage());
    }
  }

  public void execute(InputStream inputStream) throws IOException {
    execute(new BufferedReader(new InputStreamReader(inputStream)));
  }
  
  public void execute(String fileName) throws FileNotFoundException, IOException {
    execute(new FileInputStream(fileName));
  }

  public Database getDatabase() {
    return database;
  }

  public void setDatabase(Database database) {
    this.database = database;
  }

  public long getScriptTime() {
    return scriptTime;
  }

  public long getErrorCount() {
    return errorCount;
  }

}

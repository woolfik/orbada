package pl.mpak.orbada.oracle.gui.scheduler;

import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * ORBADA (1.3.12): odczyt chaina Oracle Scheduler do podgladu (kroki, reguly, uruchomienia i stan krokow)
 * oraz akcje na uruchomieniu: ponowienie / pominiecie kroku (ALTER_RUNNING_CHAIN), uruchomienie chaina od kroku
 * (RUN_CHAIN z lista stanow krokow), zatrzymanie (STOP_JOB). Czysty JDBC, bez Swinga.
 */
class SchedulerChainData {

  /** Uruchomienie chaina: biezace (ALL_SCHEDULER_RUNNING_CHAINS) albo zakonczone (CHAIN_LOG_ID w historii) */
  static class Run {
    final String jobOwner;
    final String jobName;
    /** null dla biezacego uruchomienia */
    final String chainLogId;
    /** stan joba (RUNNING, CHAIN_STALLED...) albo wynik zakonczonego uruchomienia */
    final String state;
    final String date;

    Run(String jobOwner, String jobName, String chainLogId, String state, String date) {
      this.jobOwner = jobOwner;
      this.jobName = jobName;
      this.chainLogId = chainLogId;
      this.state = state;
      this.date = date;
    }

    boolean isRunning() {
      return chainLogId == null;
    }

    String key() {
      return jobOwner + "." + jobName + "#" + (chainLogId == null ? "" : chainLogId);
    }

    @Override
    public String toString() {
      return jobOwner + "." + jobName + "  -  " + (state == null ? "?" : state) + (date != null ? "  -  " + date : "");
    }
  }

  private final static String DATE = "'YYYY-MM-DD HH24:MI:SS'";

  /** Kroki i reguly chaina */
  static SchedulerChainGraph load(Connection c, String owner, String chain) throws SQLException {
    SchedulerChainGraph g = new SchedulerChainGraph();
    try (PreparedStatement ps = c.prepareStatement(
        "select step_name, step_type, program_owner, program_name, event_schedule_name, skip, pause\n"
        + "  from all_scheduler_chain_steps where owner = ? and chain_name = ? order by step_name")) {
      ps.setString(1, owner);
      ps.setString(2, chain);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          String program = rs.getString(4);
          if (program != null && rs.getString(3) != null && !rs.getString(3).equals(owner)) {
            program = rs.getString(3) + "." + program;
          }
          if (program == null) {
            program = rs.getString(5);
          }
          g.addStep(rs.getString(1), rs.getString(2), program, "TRUE".equals(rs.getString(6)), "TRUE".equals(rs.getString(7)));
        }
      }
    }
    try (PreparedStatement ps = c.prepareStatement(
        "select rule_name, condition, action from all_scheduler_chain_rules\n"
        + " where owner = ? and chain_name = ? order by rule_name")) {
      ps.setString(1, owner);
      ps.setString(2, chain);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          g.addRule(rs.getString(1), rs.getString(2), rs.getString(3));
        }
      }
    }
    return g;
  }

  /** Biezace uruchomienia (na poczatku) i ostatnie zakonczone (z 30 dni, najwyzej 15) */
  static List<Run> runs(Connection c, String owner, String chain) throws SQLException {
    List<Run> list = new ArrayList<Run>();
    Set<String> running = new HashSet<String>();
    try (PreparedStatement ps = c.prepareStatement(
        "select r.owner, r.job_name, max(j.state), to_char(min(r.start_date), " + DATE + ")\n"
        + "  from all_scheduler_running_chains r\n"
        + "  left join all_scheduler_jobs j on j.owner = r.owner and j.job_name = r.job_name\n"
        + " where r.chain_owner = ? and r.chain_name = ?\n"
        + " group by r.owner, r.job_name order by 4 desc nulls first")) {
      ps.setString(1, owner);
      ps.setString(2, chain);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          list.add(new Run(rs.getString(1), rs.getString(2), null, rs.getString(3), rs.getString(4)));
          running.add(rs.getString(1) + "." + rs.getString(2));
        }
      }
    }
    // kroki chaina zapisuja w historii CHAIN_LOG_ID (wspolny dla calego uruchomienia), ale bez nazwy chaina.
    // Kandydaci: uruchomienia, ktorych wszystkie kroki sa krokami tego chaina; o przynaleznosci decyduje job
    // (belongs) - rozne chainy maja czesto te same nazwy krokow
    try (PreparedStatement ps = c.prepareStatement(
        "with r as (\n"
        + "  select owner, job_name, job_subname, status, log_date,\n"
        + "         regexp_substr(additional_info, 'CHAIN_LOG_ID=\"([0-9]+)\"', 1, 1, null, 1) id\n"
        + "    from all_scheduler_job_run_details\n"
        + "   where log_date > systimestamp - interval '30' day and additional_info like '%CHAIN_LOG_ID=%'),\n"
        + "s as (select step_name from all_scheduler_chain_steps where owner = ? and chain_name = ?),\n"
        + "g as (\n"
        + "  select owner, job_name, id, max(log_date) last_date, max(case when job_subname is null then status end) status,\n"
        + "         count(job_subname) steps,\n"
        + "         count(case when job_subname is not null and job_subname not in (select step_name from s) then 1 end) other\n"
        + "    from r group by owner, job_name, id)\n"
        + "select g.owner, g.job_name, g.id, to_char(g.last_date, " + DATE + "), g.status,\n"
        + "       j.job_name, j.job_type, j.job_action\n"
        + "  from g left join all_scheduler_jobs j on j.owner = g.owner and j.job_name = g.job_name\n"
        + " where g.steps > 0 and g.other = 0\n"
        + " order by g.last_date desc fetch first 200 rows only")) {
      ps.setString(1, owner);
      ps.setString(2, chain);
      try (ResultSet rs = ps.executeQuery()) {
        int count = 0;
        while (rs.next() && count < 15) {
          String status = rs.getString(5);
          if (status == null && running.contains(rs.getString(1) + "." + rs.getString(2))) {
            // to biezace uruchomienie (jeszcze bez wpisu o zakonczeniu)
            continue;
          }
          if (belongs(rs.getString(2), rs.getString(6) != null, rs.getString(7), rs.getString(8), owner, chain)) {
            list.add(new Run(rs.getString(1), rs.getString(2), rs.getString(3), status, rs.getString(4)));
            count++;
          }
        }
      }
    }
    return list;
  }

  /**
   * Czy zakonczone uruchomienie (job) nalezy do chaina: istniejacy job - typ CHAIN i JOB_ACTION wskazuje chain;
   * job juz usuniety (jednorazowe RUN_CHAIN) - nazwa wg konwencji Oracle RUN_CHAIN$nazwa_chaina...
   */
  static boolean belongs(String jobName, boolean jobExists, String jobType, String jobAction, String owner, String chain) {
    if (jobExists) {
      if (!"CHAIN".equals(jobType) || jobAction == null) {
        return false;
      }
      String a = jobAction.replace("\"", "").trim().toUpperCase(java.util.Locale.ROOT);
      String c = chain.toUpperCase(java.util.Locale.ROOT);
      return a.equals(c) || a.equals(owner.toUpperCase(java.util.Locale.ROOT) + "." + c);
    }
    return jobName.toUpperCase(java.util.Locale.ROOT).startsWith("RUN_CHAIN$" + chain.toUpperCase(java.util.Locale.ROOT));
  }

  /** Stan krokow wybranego uruchomienia w wezlach grafu */
  static void applyState(Connection c, SchedulerChainGraph g, Run run, String owner, String chain) throws SQLException {
    g.clearState();
    if (run == null) {
      return;
    }
    if (run.isRunning()) {
      java.sql.Timestamp since = null;
      try (PreparedStatement ps = c.prepareStatement(
          "select step_name, state, error_code, to_char(start_date, " + DATE + "), duration, start_date\n"
          + "  from all_scheduler_running_chains\n"
          + " where owner = ? and job_name = ? and chain_owner = ? and chain_name = ?")) {
        ps.setString(1, run.jobOwner);
        ps.setString(2, run.jobName);
        ps.setString(3, owner);
        ps.setString(4, chain);
        try (ResultSet rs = ps.executeQuery()) {
          while (rs.next()) {
            SchedulerChainGraph.Node n = g.step(rs.getString(1));
            if (n != null) {
              n.state = rs.getString(2);
              n.errorCode = rs.getString(3);
              n.startDate = rs.getString(4);
              n.duration = duration(rs.getString(5));
            }
            java.sql.Timestamp t = rs.getTimestamp(6);
            if (t != null && (since == null || t.before(since))) {
              since = t;
            }
          }
        }
      }
      if (since == null) {
        return;
      }
      // tresc bledu kroku: ostatni wpis historii kroku tego joba od startu biezacego uruchomienia
      // (wczesniejsze uruchomienia tego samego joba maja starsze wpisy)
      try (PreparedStatement ps = c.prepareStatement(
          "select job_subname, additional_info from (\n"
          + "  select job_subname, additional_info, row_number() over (partition by job_subname order by log_date desc) rn\n"
          + "    from all_scheduler_job_run_details\n"
          + "   where owner = ? and job_name = ? and job_subname is not null and status <> 'SUCCEEDED'\n"
          + "     and log_date >= ?)\n"
          + " where rn = 1")) {
        ps.setString(1, run.jobOwner);
        ps.setString(2, run.jobName);
        ps.setTimestamp(3, since);
        try (ResultSet rs = ps.executeQuery()) {
          while (rs.next()) {
            SchedulerChainGraph.Node n = g.step(rs.getString(1));
            if (n != null && n.errorCode != null && !"0".equals(n.errorCode)) {
              n.info = error(rs.getString(2));
            }
          }
        }
      }
      return;
    }
    try (PreparedStatement ps = c.prepareStatement(
        "select job_subname, status, error#, additional_info, to_char(actual_start_date, " + DATE + "), run_duration from (\n"
        + "  select d.*, row_number() over (partition by job_subname order by log_date desc) rn\n"
        + "    from all_scheduler_job_run_details d\n"
        + "   where owner = ? and job_name = ? and job_subname is not null and additional_info like ?)\n"
        + " where rn = 1")) {
      ps.setString(1, run.jobOwner);
      ps.setString(2, run.jobName);
      ps.setString(3, "%CHAIN_LOG_ID=\"" + run.chainLogId + "\"%");
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          SchedulerChainGraph.Node n = g.step(rs.getString(1));
          if (n != null) {
            n.state = rs.getString(2);
            n.errorCode = rs.getString(3);
            n.info = error(rs.getString(4));
            n.startDate = rs.getString(5);
            n.duration = duration(rs.getString(6));
          }
        }
      }
    }
    // kroki bez wpisu w historii nie zostaly uruchomione
    for (SchedulerChainGraph.Node n : g.steps()) {
      if (n.state == null) {
        n.state = "NOT_STARTED";
      }
    }
  }

  /** Tresc bledu z ADDITIONAL_INFO (od "ORA-"), bez CHAIN_LOG_ID i STEP_NAME */
  static String error(String info) {
    if (info == null) {
      return null;
    }
    int i = info.indexOf("ORA-");
    return i >= 0 ? info.substring(i).trim() : null;
  }

  private final static java.util.regex.Pattern INTERVAL =
    java.util.regex.Pattern.compile("\\+?(\\d+) (\\d+):(\\d+):(\\d+)(?:\\.\\d*)?");

  /** INTERVAL DAY TO SECOND ("+00 00:00:01.234000", "0 0:0:1.2") -> "00:00:01" (z dniami: "2d 01:00:00") */
  static String duration(String s) {
    if (s == null) {
      return null;
    }
    java.util.regex.Matcher m = INTERVAL.matcher(s.trim());
    if (!m.matches()) {
      return s.trim();
    }
    int days = Integer.parseInt(m.group(1));
    String hms = String.format("%02d:%02d:%02d", Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)),
      Integer.parseInt(m.group(4)));
    return days > 0 ? days + "d " + hms : hms;
  }

  /** Nazwa w SQL: zwykla (wielkie litery) bez cudzyslowow, inna w cudzyslowach */
  static String sqlName(String name) {
    if (name.matches("[A-Z][A-Z0-9_$#]*")) {
      return name;
    }
    return "\"" + name.replace("\"", "\"\"") + "\"";
  }

  static String literal(String s) {
    return "'" + s.replace("'", "''") + "'";
  }

  static String currentUser(Connection c) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement("select user from dual"); ResultSet rs = ps.executeQuery()) {
      return rs.next() ? rs.getString(1) : null;
    }
  }

  /**
   * Blok PL/SQL zmiany stanu kroku biezacego uruchomienia (NOT_STARTED - krok zostanie uruchomiony ponownie wg
   * regul, SUCCEEDED - krok pominiety, chain idzie dalej). Oracle sam ocenia reguly po zmianie.
   */
  static String alterBlock(Run run, String step, String state) {
    return "begin dbms_scheduler.alter_running_chain(" + literal(sqlName(run.jobOwner) + "." + sqlName(run.jobName))
      + ", " + literal(step) + ", 'STATE', " + literal(state) + "); end;";
  }

  /**
   * Zmiana stanu kroku. Ocena regul po zmianie dziala z uprawnieniami wywolujacego, a uprawnienia z rol (DBA)
   * nie wystarczaja do zestawu regul innego schematu (ORA-04060, chain konczy sie bledem) - dlatego gdy
   * zalogowany uzytkownik nie jest wlascicielem joba, zmiane wykonuje jednorazowy job w schemacie wlasciciela
   * (wymaga CREATE ANY JOB).
   * @return true - zmiana zlecona jobowi (wykona sie za chwile)
   */
  static boolean alterStep(Connection c, Run run, String step, String state, String user) throws SQLException {
    execute(c, alterSql(run, step, state, user));
    return viaJob(run, user);
  }

  /** true - zmiane stanu kroku wykona job w schemacie wlasciciela joba (zalogowany nie jest wlascicielem) */
  static boolean viaJob(Run run, String user) {
    return !run.jobOwner.equals(user);
  }

  /** Blok PL/SQL zmiany stanu kroku - pokazywany w oknie przed wykonaniem i wykonywany bez zmian */
  static String alterSql(Run run, String step, String state, String user) {
    String block = alterBlock(run, step, state);
    if (!viaJob(run, user)) {
      return block;
    }
    return "declare n varchar2(128); begin\n"
      + "  n := dbms_scheduler.generate_job_name('ORBADA$');\n"
      + "  dbms_scheduler.create_job(job_name => " + literal(sqlName(run.jobOwner) + ".") + " || n, job_type => 'PLSQL_BLOCK',\n"
      + "    job_action => " + literal(block) + ",\n"
      + "    enabled => true, auto_drop => true, comments => 'ORBADA: alter_running_chain');\n"
      + "end;";
  }

  static void execute(Connection c, String plsql) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement(plsql)) {
      ps.execute();
    }
  }

  /**
   * Blok PL/SQL nowego uruchomienia chaina od kroku: kroki spoza kroku i jego nastepnikow oznaczone jako
   * wykonane (SUCCEEDED; FAILED, gdy regula uruchamia krok po bledzie poprzednika), reszte uruchamiaja reguly.
   * Parametry: nazwa joba (wlasciciel chaina + prefiks), wyjscie: nazwa nowego joba.
   */
  static String runFromBlock(SchedulerChainGraph g, String owner, String chain, SchedulerChainGraph.Node from) {
    return runFromSql(g, owner, chain, from).replace(SHOW_JOB, "  ? := n;\n");
  }

  private final static String SHOW_JOB = "  dbms_output.put_line(n);\n";

  /** Kod bledu kroku wymagany warunkiem reguly (pierwszy z listy), domyslnie 1 */
  static String errorCode(String condition, String step) {
    if (condition != null) {
      java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?is)(?:^|[^A-Z0-9_$#\"])\"?" + java.util.regex.Pattern.quote(step) + "\"?\\s*\\.?\\s*ERROR_CODE\\s*(?:=|IN\\s*\\()\\s*(\\d+)").matcher(condition);
      if (m.find()) {
        return m.group(1);
      }
    }
    return "1";
  }

  /** Blok nowego uruchomienia od kroku do pokazania (nazwa joba przez DBMS_OUTPUT zamiast parametru wyjscia) */
  static String runFromSql(SchedulerChainGraph g, String owner, String chain, SchedulerChainGraph.Node from) {
    List<SchedulerChainGraph.Node> done = g.doneBefore(from);
    // poprzednik, po ktorego bledzie regula uruchamia krok: stan FAILED z kodem bledu z warunku reguly
    // (np. "A ERROR_CODE = 20001", ":A.error_code IN (20001, 20002)"), bez kodu - FAILED 1
    java.util.Map<SchedulerChainGraph.Node, String> failed = new java.util.HashMap<SchedulerChainGraph.Node, String>();
    for (SchedulerChainGraph.Edge e : g.edges) {
      if (e.to == from && !e.back && e.kind == SchedulerChainGraph.Kind.FAIL) {
        failed.put(e.from, "FAILED " + errorCode(e.condition, e.from.name));
      }
    }
    StringBuilder sb = new StringBuilder("declare n varchar2(128); begin\n");
    // nazwa jak przy RUN_CHAIN bez nazwy joba (RUN_CHAIN$chain123) - po zakonczeniu i usunieciu joba historia
    // uruchomienia jest rozpoznawana po nazwie
    String prefix = "RUN_CHAIN$" + (chain.matches("[A-Z][A-Z0-9_$#]{0,90}") ? chain : "");
    sb.append("  n := dbms_scheduler.generate_job_name(").append(literal(prefix)).append(");\n");
    sb.append("  dbms_scheduler.run_chain(").append(literal(sqlName(owner) + "." + sqlName(chain))).append(", ");
    if (done.isEmpty()) {
      sb.append("start_steps => ").append(literal(from.name));
    } else {
      sb.append("step_state_list => sys.scheduler$_step_type_list(");
      for (int i = 0; i < done.size(); i++) {
        SchedulerChainGraph.Node n = done.get(i);
        sb.append(i > 0 ? ", " : "").append("sys.scheduler$_step_type(").append(literal(n.name)).append(", ")
          .append(failed.containsKey(n) ? literal(failed.get(n)) : "'SUCCEEDED'").append(")");
      }
      sb.append(")");
    }
    sb.append(", job_name => ").append(literal(sqlName(owner) + ".")).append(" || n);\n");
    sb.append(SHOW_JOB).append("end;");
    return sb.toString();
  }

  /** @return nazwa joba nowego uruchomienia (w schemacie wlasciciela chaina) */
  static String runFrom(Connection c, SchedulerChainGraph g, String owner, String chain, SchedulerChainGraph.Node from)
      throws SQLException {
    try (CallableStatement cs = c.prepareCall(runFromBlock(g, owner, chain, from))) {
      cs.registerOutParameter(1, Types.VARCHAR);
      cs.execute();
      return cs.getString(1);
    }
  }

  static void stop(Connection c, Run run) throws SQLException {
    execute(c, stopSql(run));
  }

  static String stopSql(Run run) {
    return "begin dbms_scheduler.stop_job(" + literal(sqlName(run.jobOwner) + "." + sqlName(run.jobName)) + "); end;";
  }

}

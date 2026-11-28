package pl.mpak.orbada.datamove.schema;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import pl.mpak.orbada.datamove.schema.SchemaModel.Code;
import pl.mpak.orbada.datamove.schema.SchemaModel.Column;
import pl.mpak.orbada.datamove.schema.SchemaModel.Constraint;
import pl.mpak.orbada.datamove.schema.SchemaModel.Index;
import pl.mpak.orbada.datamove.schema.SchemaModel.Schema;
import pl.mpak.orbada.datamove.schema.SchemaModel.Sequence;
import pl.mpak.orbada.datamove.schema.SchemaModel.Table;

/**
 * ORBADA (I1): wczytanie schematu. Oracle - slownik ALL_* (takze przez dblink: ALL_TABLES@link...),
 * pozostale bazy - metadane JDBC (tabele, kolumny, klucze, indeksy) i INFORMATION_SCHEMA.VIEWS.
 */
public class SchemaLoader {

  /** Co wczytac */
  public static class Options {
    public boolean tables = true;
    public boolean sequences = true;
    public boolean views = true;
    public boolean code = true;
    /** maska nazw (LIKE), pusta - wszystkie */
    public String mask;
    /** komentarze tabel, widokow i kolumn (I22; w Oracle dodatkowe zapytania, w JDBC zawsze z REMARKS) */
    public boolean comments;
  }

  public static final String[] CODE_TYPES = {"TYPE", "PACKAGE", "FUNCTION", "PROCEDURE", "PACKAGE BODY", "TYPE BODY", "TRIGGER"};

  private static final Pattern GENERATED = Pattern.compile("SYS_C\\d+|SYS_IL\\w+|CONSTRAINT_[0-9A-F_]+|PRIMARY_KEY_[0-9A-F]+|FK_[0-9A-F]{8,}|UK_[0-9A-F]{8,}");

  private volatile boolean cancelled;

  public void cancel() {
    cancelled = true;
  }

  private void checkCancel() throws SQLException {
    if (cancelled) {
      throw new SQLException("Cancelled");
    }
  }

  public static boolean isOracle(Connection conn) throws SQLException {
    String p = conn.getMetaData().getDatabaseProductName();
    return p != null && p.toLowerCase(Locale.ROOT).contains("oracle");
  }

  /** Biezacy schemat polaczenia */
  public static String currentSchema(Connection conn) {
    try {
      if (isOracle(conn)) {
        Statement st = conn.createStatement();
        try {
          ResultSet rs = st.executeQuery("select sys_context('USERENV', 'CURRENT_SCHEMA') from dual");
          try {
            if (rs.next()) {
              return rs.getString(1);
            }
          } finally {
            rs.close();
          }
        } finally {
          st.close();
        }
      }
      String s = null;
      try {
        s = conn.getSchema();
      } catch (Throwable ex) {
        // stary sterownik
      }
      if (s == null || s.length() == 0) {
        s = useCatalog(conn.getMetaData()) ? conn.getCatalog() : null;
      }
      return s;
    } catch (SQLException ex) {
      return null;
    }
  }

  /** Lista schematow (Oracle: uzytkownicy, takze po drugiej stronie dblinka) */
  public static List<String> schemaNames(Connection conn, String dblink) {
    List<String> list = new ArrayList<String>();
    try {
      if (isOracle(conn)) {
        Statement st = conn.createStatement();
        try {
          ResultSet rs = st.executeQuery("select username from all_users" + link(dblink) + " order by username");
          while (rs.next()) {
            list.add(rs.getString(1));
          }
          rs.close();
        } finally {
          st.close();
        }
        return list;
      }
      DatabaseMetaData md = conn.getMetaData();
      ResultSet rs = useCatalog(md) ? md.getCatalogs() : md.getSchemas();
      try {
        while (rs.next()) {
          list.add(rs.getString(1));
        }
      } finally {
        rs.close();
      }
    } catch (SQLException ex) {
      // pusta lista - uzytkownik wpisze nazwe
    }
    return list;
  }

  /** Dblinki widoczne dla uzytkownika (Oracle) */
  public static List<String> dblinks(Connection conn) {
    List<String> list = new ArrayList<String>();
    try {
      if (!isOracle(conn)) {
        return list;
      }
      Statement st = conn.createStatement();
      try {
        ResultSet rs = st.executeQuery("select db_link from all_db_links order by db_link");
        while (rs.next()) {
          list.add(rs.getString(1));
        }
        rs.close();
      } finally {
        st.close();
      }
    } catch (SQLException ex) {
      // brak
    }
    return list;
  }

  static boolean useCatalog(DatabaseMetaData md) throws SQLException {
    // MySQL: baza = katalog, schematow brak
    return !md.supportsSchemasInTableDefinitions() && md.supportsCatalogsInTableDefinitions();
  }

  private static String link(String dblink) {
    return dblink == null || dblink.trim().length() == 0 ? "" : "@" + dblink.trim();
  }

  public Schema load(Connection conn, String schema, String dblink, Options o) throws SQLException {
    if (schema == null || schema.trim().length() == 0) {
      throw new SQLException("Schema not specified");
    }
    Schema s = new Schema();
    s.name = schema.trim();
    s.dblink = dblink == null || dblink.trim().length() == 0 ? null : dblink.trim();
    if (isOracle(conn)) {
      new Oracle(conn, s, o).load();
    } else {
      if (s.dblink != null) {
        throw new SQLException("Database links are supported only for Oracle");
      }
      loadJdbc(conn, s, o);
    }
    return s;
  }

  // ------------------------------------------------------------------ Oracle

  /** Wczytanie ze slownika Oracle */
  private class Oracle {
    final Connection conn;
    final Schema s;
    final Options o;
    final String l;
    final String mask;
    final boolean vc;
    /** indeksy uzywane przez PK/UK - pomijane na liscie indeksow */
    final Set<String> constraintIndexes = new HashSet<String>();

    Oracle(Connection conn, Schema s, Options o) throws SQLException {
      this.conn = conn;
      this.s = s;
      this.o = o;
      this.l = link(s.dblink);
      this.mask = o.mask == null || o.mask.trim().length() == 0 ? "%" : o.mask.trim();
      // kolumny *_VC (VARCHAR2 zamiast LONG) od 12.2
      boolean v = false;
      try {
        v = query("select count(*) from all_tab_columns" + l + " where owner = 'SYS' and table_name = 'ALL_TAB_COLUMNS' and column_name = 'DATA_DEFAULT_VC'",
          new Object[0]).get(0)[0].toString().equals("1");
      } catch (SQLException ex) {
        v = false;
      }
      this.vc = v;
    }

    List<Object[]> query(String sql, Object[] args) throws SQLException {
      List<Object[]> rows = new ArrayList<Object[]>();
      PreparedStatement ps = conn.prepareStatement(sql);
      try {
        for (int i = 0; i < args.length; i++) {
          ps.setObject(i + 1, args[i]);
        }
        ResultSet rs = ps.executeQuery();
        try {
          int n = rs.getMetaData().getColumnCount();
          while (rs.next()) {
            checkCancel();
            Object[] r = new Object[n];
            for (int i = 0; i < n; i++) {
              // LONG (DATA_DEFAULT, TEXT...) czytany jako tekst, liczby jako BigDecimal
              int t = rs.getMetaData().getColumnType(i + 1);
              r[i] = t == Types.NUMERIC || t == Types.DECIMAL ? rs.getBigDecimal(i + 1) : rs.getString(i + 1);
            }
            rows.add(r);
          }
        } finally {
          rs.close();
        }
      } finally {
        ps.close();
      }
      return rows;
    }

    String str(Object o) {
      return o == null ? null : o.toString();
    }

    void load() throws SQLException {
      if (o.tables || o.views) {
        loadTablesAndColumns();
      }
      if (o.tables) {
        loadConstraints();
        loadIndexes();
      }
      if (o.sequences) {
        loadSequences();
      }
      if (o.views) {
        loadViews();
      }
      if (o.code) {
        loadCode();
      }
      if (o.comments && (o.tables || o.views)) {
        loadComments();
      }
    }

    /** Komentarze tabel, widokow i ich kolumn (I22) */
    void loadComments() throws SQLException {
      for (Object[] r : query("select table_name, table_type, comments from all_tab_comments" + l
        + " where owner = ? and table_name like ? and comments is not null", new Object[] {s.name, mask})) {
        Table t = s.tables.get(str(r[0]));
        if (t != null) {
          t.comment = str(r[2]);
        }
        Code v = s.code.get(SchemaModel.VIEW + "/" + str(r[0]));
        if (v != null) {
          v.comment = str(r[2]);
        }
      }
      for (Object[] r : query("select table_name, column_name, comments from all_col_comments" + l
        + " where owner = ? and table_name like ? and comments is not null", new Object[] {s.name, mask})) {
        Table t = s.tables.get(str(r[0]));
        Column c = t == null ? null : t.columns.get(str(r[1]));
        if (c == null) {
          List<Column> cols = viewColumns.get(str(r[0]));
          if (cols != null) {
            for (Column vc : cols) {
              if (vc.name.equals(str(r[1]))) {
                c = vc;
              }
            }
          }
        }
        if (c != null) {
          c.comment = str(r[2]);
        }
      }
    }

    Map<String, List<Column>> viewColumns = new HashMap<String, List<Column>>();

    void loadTablesAndColumns() throws SQLException {
      Set<String> tables = new HashSet<String>();
      if (o.tables) {
        for (Object[] r : query("select table_name from all_tables" + l + " where owner = ? and table_name like ?"
          + " and nested = 'NO' and secondary = 'N' and nvl(iot_type, 'IOT') = 'IOT' and table_name not like 'BIN$%'"
          + " and table_name not like 'MLOG$%' and table_name not like 'RUPD$%'"
          + " and (owner, table_name) not in (select owner, mview_name from all_mviews" + l + " where owner = ?)",
          new Object[] {s.name, mask, s.name})) {
          Table t = new Table();
          t.name = str(r[0]);
          s.tables.put(t.name, t);
          tables.add(t.name);
        }
      }
      // identity (12c+)
      Map<String, String> identity = new HashMap<String, String>();
      List<Object[]> ids;
      try {
        // BY DEFAULT ON NULL: ALL_TAB_COLS.DEFAULT_ON_NULL
        ids = query("select i.table_name, i.column_name, i.generation_type, c.default_on_null from all_tab_identity_cols" + l + " i"
          + " join all_tab_cols" + l + " c on c.owner = i.owner and c.table_name = i.table_name and c.column_name = i.column_name"
          + " where i.owner = ?", new Object[] {s.name});
      } catch (SQLException ex) {
        try {
          ids = query("select table_name, column_name, generation_type, null from all_tab_identity_cols" + l + " where owner = ?",
            new Object[] {s.name});
        } catch (SQLException ex2) {
          // przed 12c
          ids = new ArrayList<Object[]>();
        }
      }
      for (Object[] r : ids) {
        identity.put(str(r[0]) + "." + str(r[1]), str(r[2]) + ("YES".equals(str(r[3])) ? " ON NULL" : ""));
      }
      String def = vc ? "data_default_vc" : "data_default";
      for (Object[] r : query("select table_name, column_name, data_type, data_type_owner, data_length, data_precision, data_scale,"
        + " char_length, char_used, nullable, virtual_column, " + def
        + " from all_tab_cols" + l + " where owner = ? and table_name like ? and hidden_column = 'NO' and user_generated = 'YES'"
        + " order by table_name, column_id", new Object[] {s.name, mask})) {
        String table = str(r[0]);
        Table t = s.tables.get(table);
        if (t == null && !o.views) {
          continue;
        }
        Column c = new Column();
        c.name = str(r[1]);
        c.type = oracleType(str(r[2]), str(r[3]), (java.math.BigDecimal) r[4], (java.math.BigDecimal) r[5],
          (java.math.BigDecimal) r[6], (java.math.BigDecimal) r[7], str(r[8]), s.name);
        c.nullable = !"N".equals(str(r[9]));
        String d = trim(str(r[11]));
        c.identity = identity.get(table + "." + c.name);
        if ("YES".equals(str(r[10]))) {
          c.virtual = d;
        } else if (c.identity == null && (d == null || !d.contains("ISEQ$$_"))) {
          // sekwencja identity (ISEQ$$_) nigdy nie jest zwykla wartoscia domyslna
          c.defaultValue = d;
        }
        if (t != null) {
          t.columns.put(c.name, c);
        } else {
          List<Column> list = viewColumns.get(table);
          if (list == null) {
            list = new ArrayList<Column>();
            viewColumns.put(table, list);
          }
          list.add(c);
        }
      }
    }

    void loadConstraints() throws SQLException {
      String cond = vc ? "search_condition_vc" : "search_condition";
      Map<String, Constraint> byName = new HashMap<String, Constraint>();
      Map<String, String[]> refs = new HashMap<String, String[]>();
      for (Object[] r : query("select table_name, constraint_name, constraint_type, " + cond + ", r_owner, r_constraint_name,"
        + " delete_rule, generated, index_name from all_constraints" + l
        + " where owner = ? and constraint_type in ('P', 'U', 'R', 'C') and table_name like ? and table_name not like 'BIN$%'",
        new Object[] {s.name, mask})) {
        Table t = s.tables.get(str(r[0]));
        if (t == null) {
          continue;
        }
        Constraint c = new Constraint();
        c.name = str(r[1]);
        c.kind = str(r[2]).charAt(0);
        c.generatedName = "GENERATED NAME".equals(str(r[7]));
        if (c.kind == SchemaModel.CHECK) {
          c.condition = trim(str(r[3]));
          // NOT NULL kolumny - czesc definicji kolumny
          if (c.condition == null || (c.generatedName && c.condition.matches("\"[^\"]+\" IS NOT NULL"))) {
            continue;
          }
        }
        if (c.kind == SchemaModel.FOREIGN) {
          refs.put(c.name, new String[] {str(r[4]), str(r[5])});
          c.deleteRule = "NO ACTION".equals(str(r[6])) ? null : str(r[6]);
        }
        if ((c.kind == SchemaModel.PRIMARY || c.kind == SchemaModel.UNIQUE) && r[8] != null) {
          constraintIndexes.add(str(r[8]));
        }
        t.constraints.add(c);
        byName.put(c.name, c);
      }
      // kolumny ograniczen tego schematu i ograniczen wskazywanych w innych schematach
      Map<String, List<String>> cols = new HashMap<String, List<String>>();
      Map<String, String> consTable = new HashMap<String, String>();
      for (Object[] r : query("select owner, constraint_name, table_name, column_name from all_cons_columns" + l
        + " where owner = ? order by owner, constraint_name, position", new Object[] {s.name})) {
        addCol(cols, consTable, r);
      }
      boolean external = false;
      for (String[] ref : refs.values()) {
        external |= !s.name.equals(ref[0]);
      }
      if (external) {
        for (Object[] r : query("select cc.owner, cc.constraint_name, cc.table_name, cc.column_name from all_cons_columns" + l + " cc"
          + " where (cc.owner, cc.constraint_name) in (select r_owner, r_constraint_name from all_constraints" + l
          + " where owner = ? and constraint_type = 'R' and r_owner <> ?) order by cc.owner, cc.constraint_name, cc.position",
          new Object[] {s.name, s.name})) {
          addCol(cols, consTable, r);
        }
      }
      for (Constraint c : byName.values()) {
        List<String> list = cols.get(s.name + "." + c.name);
        if (list != null) {
          c.columns.addAll(list);
        }
        String[] ref = refs.get(c.name);
        if (ref != null) {
          String key = ref[0] + "." + ref[1];
          c.refTable = consTable.get(key);
          c.refSchema = s.name.equals(ref[0]) ? null : ref[0];
          if (cols.get(key) != null) {
            c.refColumns.addAll(cols.get(key));
          }
        }
      }
    }

    private void addCol(Map<String, List<String>> cols, Map<String, String> consTable, Object[] r) {
      String key = str(r[0]) + "." + str(r[1]);
      List<String> list = cols.get(key);
      if (list == null) {
        list = new ArrayList<String>();
        cols.put(key, list);
      }
      list.add(str(r[3]));
      consTable.put(key, str(r[2]));
    }

    void loadIndexes() throws SQLException {
      Map<String, Index> byName = new LinkedHashMap<String, Index>();
      Map<String, String> indexTable = new HashMap<String, String>();
      for (Object[] r : query("select index_name, table_name, uniqueness, index_type, generated from all_indexes" + l
        + " where owner = ? and table_owner = ? and table_name like ? and table_name not like 'BIN$%'"
        + " and index_type in ('NORMAL', 'NORMAL/REV', 'BITMAP', 'FUNCTION-BASED NORMAL', 'FUNCTION-BASED BITMAP')",
        new Object[] {s.name, s.name, mask})) {
        String name = str(r[0]);
        if (s.tables.get(str(r[1])) == null || constraintIndexes.contains(name) || "Y".equals(str(r[4]))) {
          continue;
        }
        Index i = new Index();
        i.name = name;
        i.unique = "UNIQUE".equals(str(r[2]));
        i.bitmap = str(r[3]).contains("BITMAP");
        byName.put(name, i);
        indexTable.put(name, str(r[1]));
      }
      if (byName.isEmpty()) {
        return;
      }
      Map<String, String> expressions = new HashMap<String, String>();
      for (Object[] r : query("select index_name, column_position, column_expression from all_ind_expressions" + l
        + " where index_owner = ?", new Object[] {s.name})) {
        expressions.put(str(r[0]) + "/" + str(r[1]), trim(str(r[2])));
      }
      for (Object[] r : query("select index_name, column_name, column_position, descend from all_ind_columns" + l
        + " where index_owner = ? order by index_name, column_position", new Object[] {s.name})) {
        Index i = byName.get(str(r[0]));
        if (i == null) {
          continue;
        }
        String e = expressions.get(str(r[0]) + "/" + str(r[2]));
        String col = e != null ? e : SchemaDdl.quoteOracle(str(r[1]));
        i.columns.add(col + ("DESC".equals(str(r[3])) ? " DESC" : ""));
      }
      for (Index i : byName.values()) {
        s.tables.get(indexTable.get(i.name)).indexes.add(i);
      }
    }

    void loadSequences() throws SQLException {
      for (Object[] r : query("select sequence_name, min_value, max_value, increment_by, cycle_flag, order_flag, cache_size, last_number"
        + " from all_sequences" + l + " where sequence_owner = ? and sequence_name like ? and sequence_name not like 'ISEQ$$%'",
        new Object[] {s.name, mask})) {
        Sequence q = new Sequence();
        q.name = str(r[0]);
        q.minValue = (java.math.BigDecimal) r[1];
        q.maxValue = (java.math.BigDecimal) r[2];
        q.increment = (java.math.BigDecimal) r[3];
        q.cycle = "Y".equals(str(r[4]));
        q.order = "Y".equals(str(r[5]));
        q.cache = r[6] == null ? 0 : ((java.math.BigDecimal) r[6]).longValue();
        q.lastNumber = (java.math.BigDecimal) r[7];
        s.sequences.put(q.name, q);
      }
    }

    void loadViews() throws SQLException {
      for (Object[] r : query("select view_name, text from all_views" + l + " where owner = ? and view_name like ?",
        new Object[] {s.name, mask})) {
        Code c = new Code();
        c.type = SchemaModel.VIEW;
        c.name = str(r[0]);
        c.text = trim(SchemaCompare.stripOwner(str(r[1]), s.name));
        List<Column> cols = viewColumns.get(c.name);
        if (cols != null) {
          for (Column col : cols) {
            c.columns.add(col.name);
          }
          c.columnInfo.addAll(cols);
        }
        s.code.put(c.type + "/" + c.name, c);
      }
    }

    /**
     * Cudzy schemat: ALL_SOURCE pokazuje ciala pakietow i typow tylko z CREATE ANY PROCEDURE, wyzwalacze z
     * CREATE ANY TRIGGER, pozostaly kod z EXECUTE ANY PROCEDURE / EXECUTE ANY TYPE (albo nadanym EXECUTE)
     */
    void hiddenCode() throws SQLException {
      // USER w zapytaniu przez dblink liczy sie lokalnie - nazwa z USER_USERS po drugiej stronie
      String user = str(query("select username from user_users" + l, new Object[0]).get(0)[0]);
      if (s.name.equals(user)) {
        return;
      }
      Set<String> privs = new HashSet<String>();
      for (Object[] r : query("select privilege from session_privs" + l, new Object[0])) {
        privs.add(str(r[0]));
      }
      if (!privs.contains("CREATE ANY PROCEDURE")) {
        s.hiddenCode.add("PACKAGE BODY");
        s.hiddenCode.add("TYPE BODY");
      }
      if (!privs.contains("CREATE ANY TRIGGER")) {
        s.hiddenCode.add("TRIGGER");
      }
      if (!privs.contains("EXECUTE ANY PROCEDURE") && !privs.contains("CREATE ANY PROCEDURE")) {
        s.hiddenCode.add("PACKAGE");
        s.hiddenCode.add("PROCEDURE");
        s.hiddenCode.add("FUNCTION");
      }
      if (!privs.contains("EXECUTE ANY TYPE") && !privs.contains("CREATE ANY TYPE")) {
        s.hiddenCode.add("TYPE");
      }
    }

    void loadCode() throws SQLException {
      try {
        hiddenCode();
      } catch (SQLException ex) {
        // nie da sie sprawdzic uprawnien (np. przez dblink) - porownujemy wszystko; usuwanie obiektow
        // nadmiarowych i tak jest domyslnie odznaczone
        s.hiddenCode.clear();
      }
      Map<String, StringBuilder> texts = new TreeMap<String, StringBuilder>();
      for (Object[] r : query("select type, name, text from all_source" + l + " where owner = ? and name like ?"
        + " and type in ('TYPE', 'PACKAGE', 'FUNCTION', 'PROCEDURE', 'PACKAGE BODY', 'TYPE BODY', 'TRIGGER')"
        + " and name not like 'BIN$%' order by type, name, line", new Object[] {s.name, mask})) {
        String key = str(r[0]) + "/" + str(r[1]);
        StringBuilder sb = texts.get(key);
        if (sb == null) {
          sb = new StringBuilder();
          texts.put(key, sb);
        }
        String line = str(r[2]);
        sb.append(line == null ? "\n" : line.endsWith("\n") ? line : line + "\n");
      }
      for (Map.Entry<String, StringBuilder> e : texts.entrySet()) {
        Code c = new Code();
        int slash = e.getKey().indexOf('/');
        c.type = e.getKey().substring(0, slash);
        c.name = e.getKey().substring(slash + 1);
        c.text = SchemaCompare.stripOwner(SchemaCompare.normalizeCode(e.getValue().toString()), s.name);
        s.code.put(e.getKey(), c);
      }
    }
  }

  /** Typ kolumny Oracle w postaci DDL */
  static String oracleType(String type, String typeOwner, java.math.BigDecimal length, java.math.BigDecimal precision,
                           java.math.BigDecimal scale, java.math.BigDecimal charLength, String charUsed, String schema) {
    if (type == null) {
      return null;
    }
    if (type.equals("VARCHAR2") || type.equals("CHAR")) {
      return type + "(" + charLength + ("C".equals(charUsed) ? " CHAR" : " BYTE") + ")";
    }
    if (type.equals("NVARCHAR2") || type.equals("NCHAR")) {
      return type + "(" + charLength + ")";
    }
    if (type.equals("NUMBER")) {
      if (precision == null) {
        return scale == null ? "NUMBER" : "NUMBER(*," + scale + ")";
      }
      return scale == null || scale.signum() == 0 ? "NUMBER(" + precision + ")" : "NUMBER(" + precision + "," + scale + ")";
    }
    if (type.equals("FLOAT")) {
      return precision == null ? "FLOAT" : "FLOAT(" + precision + ")";
    }
    if (type.equals("RAW") || type.equals("UROWID")) {
      return type + "(" + length + ")";
    }
    if (typeOwner != null && !typeOwner.equals("SYS") && !typeOwner.equals("PUBLIC")) {
      // typ obiektowy uzytkownika: z wlasnego schematu bez kwalifikatora (skrypt tworzy go w biezacym),
      // z innego schematu - schemat.typ
      return typeOwner.equals(schema) ? SchemaDdl.quoteOracle(type) : SchemaDdl.quoteOracle(typeOwner) + "." + SchemaDdl.quoteOracle(type);
    }
    return type;
  }

  static String trim(String s) {
    if (s == null) {
      return null;
    }
    String t = s.trim();
    return t.length() == 0 ? null : t;
  }

  // ------------------------------------------------------------------ JDBC

  private void loadJdbc(Connection conn, Schema s, Options o) throws SQLException {
    DatabaseMetaData md = conn.getMetaData();
    boolean cat = useCatalog(md);
    String catalog = cat ? s.name : null;
    String schema = cat ? null : s.name;
    String mask = o.mask == null || o.mask.trim().length() == 0 ? "%" : o.mask.trim();
    Set<String> views = new HashSet<String>();
    Map<String, String> viewRemarks = new HashMap<String, String>();
    ResultSet rs = md.getTables(catalog, schema, mask, new String[] {"TABLE", "VIEW"});
    try {
      while (rs.next()) {
        checkCancel();
        String name = rs.getString("TABLE_NAME");
        if ("VIEW".equals(rs.getString("TABLE_TYPE"))) {
          if (o.views) {
            views.add(name);
          }
        } else if (o.tables) {
          Table t = new Table();
          t.name = name;
          t.comment = remarks(rs);
          s.tables.put(name, t);
        }
        if ("VIEW".equals(rs.getString("TABLE_TYPE")) && o.views) {
          viewRemarks.put(name, remarks(rs));
        }
      }
    } finally {
      rs.close();
    }
    Map<String, List<Column>> viewCols = new HashMap<String, List<Column>>();
    if (!s.tables.isEmpty() || !views.isEmpty()) {
      rs = md.getColumns(catalog, schema, mask, "%");
      try {
        Map<String, TreeMap<Integer, Column>> ordered = new HashMap<String, TreeMap<Integer, Column>>();
        while (rs.next()) {
          checkCancel();
          String table = rs.getString("TABLE_NAME");
          Table t = s.tables.get(table);
          if (t == null && !views.contains(table)) {
            continue;
          }
          Column c = new Column();
          c.name = rs.getString("COLUMN_NAME");
          c.type = jdbcType(rs.getString("TYPE_NAME"), rs.getInt("DATA_TYPE"), rs.getInt("COLUMN_SIZE"),
            rs.getObject("DECIMAL_DIGITS") == null ? -1 : rs.getInt("DECIMAL_DIGITS"));
          c.nullable = rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls;
          c.defaultValue = trim(rs.getString("COLUMN_DEF"));
          c.comment = remarks(rs);
          int pos = rs.getInt("ORDINAL_POSITION");
          TreeMap<Integer, Column> m = ordered.get(table);
          if (m == null) {
            m = new TreeMap<Integer, Column>();
            ordered.put(table, m);
          }
          m.put(pos, c);
        }
        for (Map.Entry<String, TreeMap<Integer, Column>> e : ordered.entrySet()) {
          Table t = s.tables.get(e.getKey());
          for (Column c : e.getValue().values()) {
            if (t != null) {
              t.columns.put(c.name, c);
            } else {
              List<Column> list = viewCols.get(e.getKey());
              if (list == null) {
                list = new ArrayList<Column>();
                viewCols.put(e.getKey(), list);
              }
              list.add(c);
            }
          }
        }
      } finally {
        rs.close();
      }
    }
    for (Table t : s.tables.values()) {
      checkCancel();
      jdbcKeys(md, catalog, schema, s, t);
    }
    if (!views.isEmpty()) {
      Map<String, String> texts = viewTexts(conn, s.name);
      for (String v : views) {
        Code c = new Code();
        c.type = SchemaModel.VIEW;
        c.name = v;
        c.text = trim(SchemaCompare.stripOwner(texts.get(v), s.name));
        c.comment = viewRemarks.get(v);
        if (viewCols.get(v) != null) {
          for (Column col : viewCols.get(v)) {
            c.columns.add(col.name);
          }
          c.columnInfo.addAll(viewCols.get(v));
        }
        s.code.put(c.type + "/" + c.name, c);
      }
    }
  }

  /** REMARKS z metadanych JDBC (pusty - null); sterownik bez tej kolumny - null */
  private static String remarks(ResultSet rs) {
    try {
      String r = rs.getString("REMARKS");
      return r == null || r.trim().length() == 0 ? null : r.trim();
    } catch (SQLException ex) {
      return null;
    }
  }

  private static void jdbcKeys(DatabaseMetaData md, String catalog, String schema, Schema s, Table t) throws SQLException {
    // PK
    Constraint pk = null;
    TreeMap<Integer, String> pkCols = new TreeMap<Integer, String>();
    ResultSet rs = md.getPrimaryKeys(catalog, schema, t.name);
    try {
      while (rs.next()) {
        if (pk == null) {
          pk = new Constraint();
          pk.kind = SchemaModel.PRIMARY;
          pk.name = rs.getString("PK_NAME");
          pk.generatedName = pk.name == null || GENERATED.matcher(pk.name).matches();
        }
        pkCols.put(rs.getInt("KEY_SEQ"), rs.getString("COLUMN_NAME"));
      }
    } finally {
      rs.close();
    }
    if (pk != null) {
      pk.columns.addAll(pkCols.values());
      t.constraints.add(pk);
    }
    // FK
    Map<String, Constraint> fks = new LinkedHashMap<String, Constraint>();
    Map<String, TreeMap<Integer, String[]>> fkCols = new HashMap<String, TreeMap<Integer, String[]>>();
    rs = md.getImportedKeys(catalog, schema, t.name);
    try {
      while (rs.next()) {
        String name = rs.getString("FK_NAME");
        String key = name != null ? name : rs.getString("PKTABLE_NAME") + "#" + fks.size();
        Constraint fk = fks.get(key);
        if (fk == null) {
          fk = new Constraint();
          fk.kind = SchemaModel.FOREIGN;
          fk.name = name;
          fk.generatedName = name == null || GENERATED.matcher(name).matches();
          fk.refTable = rs.getString("PKTABLE_NAME");
          String refSchema = rs.getString(useCatalogSafe(md) ? "PKTABLE_CAT" : "PKTABLE_SCHEM");
          fk.refSchema = refSchema == null || refSchema.equals(s.name) ? null : refSchema;
          int rule = rs.getInt("DELETE_RULE");
          fk.deleteRule = rule == DatabaseMetaData.importedKeyCascade ? "CASCADE"
            : rule == DatabaseMetaData.importedKeySetNull ? "SET NULL" : null;
          fks.put(key, fk);
          fkCols.put(key, new TreeMap<Integer, String[]>());
        }
        fkCols.get(key).put(rs.getInt("KEY_SEQ"), new String[] {rs.getString("FKCOLUMN_NAME"), rs.getString("PKCOLUMN_NAME")});
      }
    } finally {
      rs.close();
    }
    for (Map.Entry<String, Constraint> e : fks.entrySet()) {
      for (String[] c : fkCols.get(e.getKey()).values()) {
        e.getValue().columns.add(c[0]);
        e.getValue().refColumns.add(c[1]);
      }
      t.constraints.add(e.getValue());
    }
    // indeksy (bez indeksu PK i nazw nadanych przez baze dla ograniczen)
    Map<String, Index> idx = new LinkedHashMap<String, Index>();
    Map<String, TreeMap<Integer, String>> idxCols = new HashMap<String, TreeMap<Integer, String>>();
    rs = md.getIndexInfo(catalog, schema, t.name, false, true);
    try {
      while (rs.next()) {
        if (rs.getShort("TYPE") == DatabaseMetaData.tableIndexStatistic) {
          continue;
        }
        String name = rs.getString("INDEX_NAME");
        String col = rs.getString("COLUMN_NAME");
        if (name == null || col == null) {
          continue;
        }
        Index i = idx.get(name);
        if (i == null) {
          i = new Index();
          i.name = name;
          i.unique = !rs.getBoolean("NON_UNIQUE");
          i.generatedName = GENERATED.matcher(name).matches() || (pk != null && name.equals(pk.name));
          idx.put(name, i);
          idxCols.put(name, new TreeMap<Integer, String>());
        }
        idxCols.get(name).put((int) rs.getShort("ORDINAL_POSITION"), col + ("D".equals(rs.getString("ASC_OR_DESC")) ? " DESC" : ""));
      }
    } finally {
      rs.close();
    }
    for (Index i : idx.values()) {
      i.columns.addAll(idxCols.get(i.name).values());
      // indeks klucza glownego i indeksy tworzone przez baze dla ograniczen pomijamy (H2: <FK>_INDEX_n)
      boolean fkIndex = false;
      for (Constraint fk : fks.values()) {
        fkIndex |= fk.name != null && i.name.startsWith(fk.name + "_INDEX_");
      }
      if (i.generatedName || fkIndex || (pk != null && i.unique && stripDesc(i.columns).equals(pk.columns))) {
        continue;
      }
      t.indexes.add(i);
    }
  }

  private static boolean useCatalogSafe(DatabaseMetaData md) {
    try {
      return useCatalog(md);
    } catch (SQLException ex) {
      return false;
    }
  }

  private static List<String> stripDesc(List<String> cols) {
    List<String> r = new ArrayList<String>();
    for (String c : cols) {
      r.add(c.endsWith(" DESC") ? c.substring(0, c.length() - 5) : c);
    }
    return r;
  }

  /** Tresc widokow z INFORMATION_SCHEMA.VIEWS (PostgreSQL, MySQL, H2, HSQLDB...); brak - pusta mapa */
  private static Map<String, String> viewTexts(Connection conn, String schema) {
    Map<String, String> map = new HashMap<String, String>();
    try {
      PreparedStatement ps = conn.prepareStatement("select table_name, view_definition from information_schema.views where table_schema = ?");
      try {
        ps.setString(1, schema);
        ResultSet rs = ps.executeQuery();
        while (rs.next()) {
          map.put(rs.getString(1), rs.getString(2));
        }
        rs.close();
      } finally {
        ps.close();
      }
    } catch (SQLException ex) {
      // baza bez INFORMATION_SCHEMA.VIEWS
    }
    return map;
  }

  /** Typ kolumny z metadanych JDBC */
  static String jdbcType(String typeName, int dataType, int size, int digits) {
    if (typeName == null) {
      return null;
    }
    if (typeName.indexOf('(') >= 0) {
      return typeName;
    }
    switch (dataType) {
      case Types.CHAR:
      case Types.VARCHAR:
      case Types.NCHAR:
      case Types.NVARCHAR:
      case Types.BINARY:
      case Types.VARBINARY:
        return size > 0 && size < 1000000000 ? typeName + "(" + size + ")" : typeName;
      case Types.NUMERIC:
      case Types.DECIMAL:
        if (size <= 0 || size > 1000) {
          return typeName;
        }
        return digits > 0 ? typeName + "(" + size + "," + digits + ")" : typeName + "(" + size + ")";
      default:
        return typeName;
    }
  }

}

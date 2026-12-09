package pl.mpak.orbada.gui.comps.table;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Date;
import java.util.EventObject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.ListSelectionListener;
import javax.swing.table.TableModel;

import pl.mpak.orbada.Consts;
import pl.mpak.orbada.core.Application;
import pl.mpak.orbada.plugins.providers.DatabaseInfoProvider;
import pl.mpak.orbada.util.SingleTableSelect;
import pl.mpak.orbada.util.SqlLiterals;
import pl.mpak.sky.gui.mr.ModalResult;
import pl.mpak.sky.gui.swing.Action;
import pl.mpak.sky.gui.swing.MessageBox;
import pl.mpak.sky.gui.swing.SwingUtil;
import pl.mpak.sky.gui.swing.comp.ToolButton;
import pl.mpak.usedb.core.CacheField;
import pl.mpak.usedb.core.CacheRecord;
import pl.mpak.usedb.core.Command;
import pl.mpak.usedb.core.Database;
import pl.mpak.usedb.core.DefaultQueryListener;
import pl.mpak.usedb.core.Query;
import pl.mpak.usedb.core.QueryField;
import pl.mpak.usedb.gui.swing.QueryTableModel;
import pl.mpak.usedb.util.JdbcUtil;
import pl.mpak.usedb.util.SQLUtil;
import pl.mpak.util.ExceptionUtil;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;
import pl.mpak.util.variant.Variant;

/**
 * ORBADA (F16): edycja danych tabeli w siatce wyniku - nawigator w stylu TDBNavigator
 * (pierwszy, poprzedni, nastepny, ostatni, dodaj, usun, edycja, zatwierdz, anuluj) i skrypt SQL
 * wykonanych zmian z literalami (do wklejenia do skryptow).
 * <p>Edycja tylko tabel (wg metadanych JDBC - nie widokow ani synonimow) z kluczem glownym,
 * indeksem unikalnym albo pseudokolumna (ROWID) w wyniku. Zmiany wierszy zapisywane od razu
 * (UPDATE / INSERT / DELETE z parametrami), transakcja wg ustawienia polaczenia.
 */
public class TableEditor {

  private final static StringManager stringManager = StringManagerFactory.getStringManager(Consts.class);

  private final Component owner;
  private final DataTable table;

  /** nazwa z panelu zawartosci (nazwy jak w slowniku bazy) */
  private String catalogName;
  private String schemaName;
  private String tableName;
  /** nazwa z zapytania (edytor SQL) - rozwiazywana przy wlaczeniu edycji */
  private SingleTableSelect.Result sqlTarget;
  private String sqlTargetError;

  private String targetText;
  private String[] keyColumns;
  /** kolumny tabeli: nazwa wielkimi literami -> nazwa w bazie */
  private Map<String, String> tableColumns;
  private SqlLiterals.Dialect dialect;

  private boolean editing;
  private CacheRecord current;
  private int currentRow = -1;
  private CacheRecord inserted;
  private boolean moving;
  private final StringBuilder script = new StringBuilder();
  private String scriptTarget;

  private final Action cmFirst = new Action();
  private final Action cmPrior = new Action();
  private final Action cmNext = new Action();
  private final Action cmLast = new Action();
  private final Action cmInsert = new Action();
  private final Action cmDelete = new Action();
  private final Action cmEdit = new Action();
  private final Action cmPost = new Action();
  private final Action cmCancel = new Action();
  private final Action cmScript = new Action();
  private final List<AbstractButton> editButtons = new ArrayList<AbstractButton>();

  public TableEditor(Component owner, DataTable table) {
    this.owner = owner;
    this.table = table;
    init();
  }

  private void init() {
    setup(cmFirst, "move_all_left.gif", "first", null);
    setup(cmPrior, "move_left.gif", "prior", null);
    setup(cmNext, "move_right.gif", "next", null);
    setup(cmLast, "move_all_right.gif", "last", null);
    setup(cmInsert, "add8.gif", "insert", KeyStroke.getKeyStroke(KeyEvent.VK_INSERT, 0));
    setup(cmDelete, "minus9.gif", "delete", KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, InputEvent.CTRL_MASK));
    setup(cmEdit, "edit_table.gif", "edit", null);
    setup(cmPost, "commit10.gif", "post", KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.CTRL_MASK));
    setup(cmCancel, "rollback10.gif", "cancel", null);
    setup(cmScript, "db_sql_store.gif", "script", null);
    cmFirst.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        moveTo(0);
      }
    });
    cmPrior.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        moveTo(table.getSelectedRow() - 1);
      }
    });
    cmNext.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        moveTo(table.getSelectedRow() + 1);
      }
    });
    cmLast.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        last();
      }
    });
    cmInsert.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        insert();
      }
    });
    cmDelete.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        delete();
      }
    });
    cmEdit.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        setEditing(!editing);
      }
    });
    cmPost.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        post();
      }
    });
    cmCancel.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        cancel();
      }
    });
    cmScript.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        showScript();
      }
    });

    for (Class<?> c : new Class<?>[] {Object.class, Boolean.class, String.class, Number.class, Date.class, Time.class, Timestamp.class}) {
      table.setDefaultEditor(c, cellEditor());
    }
    SwingUtil.addAction(table, cmInsert);
    SwingUtil.addAction(table, cmDelete);
    SwingUtil.addAction(table, cmPost);

    table.getSelectionModel().addListSelectionListener(new ListSelectionListener() {
      public void valueChanged(ListSelectionEvent e) {
        if (!e.getValueIsAdjusting()) {
          rowChanged();
        }
      }
    });
    getQuery().addQueryListener(new DefaultQueryListener() {
      @Override
      public void beforeClose(EventObject e) {
        resetState();
      }
      @Override
      public void afterOpen(EventObject e) {
        updateActions();
      }
      @Override
      public void afterClose(EventObject e) {
        updateActions();
      }
    });
    updateActions();
  }

  /**
   * Edytor komorki: czcionka siatki i cienka ramka - domyslne pole tekstowe ma wieksza czcionke
   * i ramke z marginesem, przez co tekst byl uciety w niskim wierszu.
   */
  private DefaultCellEditor cellEditor() {
    final JTextField field = new JTextField();
    field.setBorder(BorderFactory.createLineBorder(java.awt.Color.GRAY));
    return new DefaultCellEditor(field) {
      @Override
      public Component getTableCellEditorComponent(javax.swing.JTable t, Object value, boolean isSelected, int row, int column) {
        Component c = super.getTableCellEditorComponent(t, value, isSelected, row, column);
        c.setFont(t.getFont());
        return c;
      }
    };
  }

  private void setup(Action a, String icon, String name, KeyStroke key) {
    a.setActionCommandKey("TableEditor-" + name);
    a.setSmallIcon(pl.mpak.sky.gui.swing.ImageManager.getImage("/pl/mpak/res/icons/" + icon));
    a.setText(stringManager.getString("TableEditor-" + name));
    a.setTooltip(stringManager.getString("TableEditor-" + name + "-hint"));
    if (key != null) {
      a.setShortCut(key);
    }
  }

  private Query getQuery() {
    return table.getQuery();
  }

  private Database getDatabase() {
    return getQuery().getDatabase();
  }

  /** Tabela z panelu zawartosci; przerywa edycje (niezapisane zmiany wiersza przepadaja) */
  public void setTable(String catalogName, String schemaName, String tableName) {
    if (!setEditing(false)) {
      resetState();
    }
    this.catalogName = catalogName == null || catalogName.length() == 0 ? null : catalogName;
    this.schemaName = schemaName == null || schemaName.length() == 0 ? null : schemaName;
    this.tableName = tableName;
    this.sqlTarget = null;
    this.sqlTargetError = null;
    keyColumns = null;
  }

  /** Tabela z tekstu zapytania (edytor SQL); przerywa edycje bez zapisu (nowe zapytanie) */
  public void setSqlText(String sqlText) {
    resetState();
    tableName = null;
    keyColumns = null;
    sqlTarget = SingleTableSelect.parse(sqlText);
    sqlTargetError = sqlTarget.isOk() ? null : sqlError(sqlTarget);
  }

  private static String sqlError(SingleTableSelect.Result r) {
    String text = stringManager.getString("TableEditor-sql-" + r.error);
    return r.word == null ? text : text + " (" + r.word + ")";
  }

  public Action getEditAction() {
    return cmEdit;
  }

  public boolean isEditing() {
    return editing;
  }

  /** Czy jest wiersz ze zmianami do zapisania */
  public boolean isModified() {
    stopCellEditing(false);
    return current != null && (current.isChanged() || current == inserted);
  }

  /**
   * Dodaje przyciski nawigatora do paska (edycja - takze przycisk wlaczenia edycji).
   */
  public void addButtons(Container bar, boolean withEdit, Dimension size) {
    Action[] list = withEdit
      ? new Action[] {cmEdit, null, cmFirst, cmPrior, cmNext, cmLast, null, cmInsert, cmDelete, cmPost, cmCancel, null, cmScript}
      : new Action[] {cmFirst, cmPrior, cmNext, cmLast, null, cmInsert, cmDelete, cmPost, cmCancel, null, cmScript};
    for (Action a : list) {
      if (a == null) {
        if (bar instanceof javax.swing.JToolBar) {
          ((javax.swing.JToolBar) bar).addSeparator();
        } else {
          javax.swing.JSeparator sep = new javax.swing.JSeparator(javax.swing.SwingConstants.VERTICAL);
          sep.setPreferredSize(new Dimension(4, size == null ? 16 : size.height));
          bar.add(sep);
        }
        continue;
      }
      ToolButton b = new ToolButton();
      b.setAction(a);
      b.setFocusable(false);
      b.setHideActionText(true);
      if (size != null) {
        b.setPreferredSize(size);
      }
      if (a == cmEdit) {
        editButtons.add(b);
      }
      bar.add(b);
    }
  }

  /** Przycisk przelaczajacy edycje utworzony poza edytorem (stan zaznaczenia) */
  public void addEditButton(AbstractButton b) {
    editButtons.add(b);
  }

  // ------------------------------------------------------------ wlaczanie edycji

  /** Wlacza / wylacza edycje; przy wylaczaniu zapisuje zmiany biezacego wiersza (blad - edycja zostaje) */
  public boolean setEditing(boolean on) {
    if (on == editing) {
      return true;
    }
    if (on) {
      if (!getQuery().isActive()) {
        return false;
      }
      String error = prepare();
      if (error != null) {
        showMessage(error, MessageBox.INFORMATION);
        return false;
      }
      editing = true;
      currentRow = table.getSelectedRow();
      current = record(currentRow);
    } else {
      if (getQuery().isActive() && !post()) {
        return false;
      }
      editing = false;
      current = null;
      currentRow = -1;
      inserted = null;
    }
    ((QueryTableModel) table.getModel()).setEditable(editing);
    updateActions();
    return true;
  }

  /** Bez zapisu: koniec edycji, niezapisane zmiany odrzucone (zamkniecie, odswiezenie) */
  public void resetState() {
    if (table.isEditing() && table.getCellEditor() != null) {
      table.getCellEditor().cancelCellEditing();
    }
    if (current != null) {
      undo(current);
    }
    editing = false;
    current = null;
    currentRow = -1;
    inserted = null;
    TableModel m = table.getModel();
    if (m instanceof QueryTableModel) {
      ((QueryTableModel) m).setEditable(false);
      ((QueryTableModel) m).reset();
    }
    updateActions();
  }

  /** Sprawdza, czy wynik mozna edytowac (i ustala klucz wiersza); zwraca komunikat bledu albo null */
  public String prepare() {
    keyColumns = null;
    tableColumns = null;
    if (sqlTargetError != null) {
      return stringManager.getString("TableEditor-sql-not-editable") + "\n" + sqlTargetError;
    }
    if (tableName == null && sqlTarget == null) {
      return stringManager.getString("TableEditor-sql-no-from");
    }
    try {
      Database db = getDatabase();
      DatabaseMetaData md = db.getConnection().getMetaData();
      dialect = SqlLiterals.Dialect.of(db.getConnection());
      String cat = catalogName;
      String sch = schemaName;
      String tab = tableName;
      if (sqlTarget != null) {
        String[] names = resolve(md, sqlTarget);
        cat = names[0];
        sch = names[1];
        tab = names[2];
      }
      String shown = db.quoteName(cat, sch, tab);
      // obiekt w slowniku: tylko tabela
      String esc = md.getSearchStringEscape();
      String[] found = null;
      String foundType = null;
      String currentSchema = sch == null ? currentSchema(db) : null;
      List<String[]> rows = tables(md, cat, sch, tab, esc);
      if (rows.isEmpty() && sqlTarget != null) {
        // nazwa jak w zapytaniu (np. SQLite przechowuje nazwy tak, jak je utworzono)
        String[] raw = new String[] {
          sqlTarget.catalog() == null ? null : sqlTarget.catalog().text,
          sqlTarget.schema() == null ? null : sqlTarget.schema().text,
          sqlTarget.table().text};
        if (cat == null && raw[0] == null && raw[1] != null && sch == null) {
          raw[0] = raw[1];
          raw[1] = null;
        }
        rows = tables(md, raw[0], raw[1], raw[2], esc);
      }
      for (String[] r : rows) {
        if (found == null || (currentSchema != null && currentSchema.equalsIgnoreCase(r[1]))) {
          found = r;
        }
      }
      if (found == null) {
        return String.format(stringManager.getString("TableEditor-not-found"), shown);
      }
      foundType = found[3].toUpperCase(Locale.ROOT);
      if (!(foundType.equals("TABLE") || foundType.equals("BASE TABLE") || foundType.equals("PARTITIONED TABLE"))) {
        return String.format(stringManager.getString("TableEditor-not-table"), shown, found[3]);
      }
      cat = found[0];
      sch = found[1];
      tab = found[2];
      // kolumny tabeli
      Map<String, String> columns = new LinkedHashMap<String, String>();
      Map<String, Boolean> notNull = new LinkedHashMap<String, Boolean>();
      ResultSet rs = md.getColumns(cat, sch == null ? null : like(sch, esc), like(tab, esc), null);
      try {
        while (rs.next()) {
          if (tab.equals(rs.getString("TABLE_NAME")) && (sch == null || sch.equals(rs.getString("TABLE_SCHEM")))) {
            String name = rs.getString("COLUMN_NAME");
            columns.put(name.toUpperCase(Locale.ROOT), name);
            notNull.put(name.toUpperCase(Locale.ROOT), "NO".equalsIgnoreCase(rs.getString("IS_NULLABLE")));
          }
        }
      } finally {
        rs.close();
      }
      // klucz wiersza: klucz glowny / pseudokolumna z dostawcy, potem indeks unikalny
      String[] key = providerKey(db, cat, sch, tab);
      String[] inQuery = inQuery(key);
      if (inQuery == null) {
        inQuery = inQuery(uniqueIndex(md, cat, sch, tab, esc, notNull));
      }
      if ((key == null || key.length == 0) && inQuery == null && (dialect.is("oracle") || dialect.is("sqlite"))) {
        // bez klucza: pseudokolumna wiersza (dostawca bazy zwykle podaje ja sam)
        key = new String[] {"ROWID"};
        inQuery = inQuery(key);
      }
      if (inQuery == null) {
        if (key != null && key.length > 0) {
          return String.format(stringManager.getString("TableEditor-key-not-in-query"), shown, join(key))
            + (sqlTarget == null ? "" : "\n" + String.format(stringManager.getString("TableEditor-key-hint"), join(key), shown));
        }
        return String.format(stringManager.getString("TableEditor-no-key"), shown);
      }
      keyColumns = inQuery;
      tableColumns = columns;
      targetText = db.quoteName(cat, sch, tab);
      return null;
    } catch (Exception ex) {
      ExceptionUtil.processException(ex);
      return String.format(stringManager.getString("TableEditor-check-error"), ex.getMessage());
    }
  }

  /** Obiekty o nazwie: najpierw zgodne co do znaku, a gdy ich brak - bez wzgledu na wielkosc liter */
  private static List<String[]> tables(DatabaseMetaData md, String cat, String sch, String tab, String esc) throws SQLException {
    List<String[]> exact = new ArrayList<String[]>();
    List<String[]> other = new ArrayList<String[]>();
    ResultSet rs = md.getTables(cat, sch == null ? null : like(sch, esc), like(tab, esc), null);
    try {
      while (rs.next()) {
        String rCat = rs.getString("TABLE_CAT");
        String rSch = rs.getString("TABLE_SCHEM");
        String rTab = rs.getString("TABLE_NAME");
        String rType = rs.getString("TABLE_TYPE");
        String[] row = new String[] {rCat, rSch, rTab, rType == null ? "" : rType};
        if (tab.equals(rTab) && (sch == null || sch.equals(rSch)) && (cat == null || cat.equals(rCat))) {
          exact.add(row);
        } else if (tab.equalsIgnoreCase(rTab) && (sch == null || sch.equalsIgnoreCase(rSch)) && (cat == null || cat.equalsIgnoreCase(rCat))) {
          other.add(row);
        }
      }
    } finally {
      rs.close();
    }
    return exact.isEmpty() ? other : exact;
  }

  /** Nazwy z zapytania: [katalog, schemat, tabela]; bez cudzyslowow - wielkosc liter wg bazy */
  private static String[] resolve(DatabaseMetaData md, SingleTableSelect.Result r) throws SQLException {
    String tab = stored(md, r.table());
    String sch = r.schema() == null ? null : stored(md, r.schema());
    String cat = r.catalog() == null ? null : stored(md, r.catalog());
    if (cat == null && sch != null && !md.supportsSchemasInTableDefinitions() && md.supportsCatalogsInTableDefinitions()) {
      // MySQL: baza.tabela
      cat = sch;
      sch = null;
    }
    return new String[] {cat, sch, tab};
  }

  private static String stored(DatabaseMetaData md, SingleTableSelect.Name n) throws SQLException {
    if (n.quoted) {
      return n.text;
    }
    if (md.storesUpperCaseIdentifiers()) {
      return n.text.toUpperCase(Locale.ROOT);
    }
    if (md.storesLowerCaseIdentifiers()) {
      return n.text.toLowerCase(Locale.ROOT);
    }
    return n.text;
  }

  private static String currentSchema(Database db) {
    try {
      return db.getConnection().getSchema();
    } catch (Throwable ex) {
      return null;
    }
  }

  private static String like(String name, String esc) {
    if (name == null || esc == null || esc.length() == 0) {
      return name;
    }
    return name.replace(esc, esc + esc).replace("_", esc + "_").replace("%", esc + "%");
  }

  private String[] providerKey(Database db, String cat, String sch, String tab) {
    DatabaseInfoProvider[] dips = Application.get() == null ? null : Application.get().getServiceArray(DatabaseInfoProvider.class);
    if (dips != null) {
      for (DatabaseInfoProvider dip : dips) {
        if (dip.isForDatabase(db)) {
          return dip.getUniqueIdentFields(db, cat, sch, tab);
        }
      }
    }
    return JdbcUtil.getPrimaryKeyFields(db, cat, sch, tab);
  }

  /** Pierwszy indeks unikalny z kolumnami NOT NULL */
  private static String[] uniqueIndex(DatabaseMetaData md, String cat, String sch, String tab, String esc, Map<String, Boolean> notNull) {
    Map<String, java.util.TreeMap<Integer, String>> indexes = new LinkedHashMap<String, java.util.TreeMap<Integer, String>>();
    try {
      ResultSet rs = md.getIndexInfo(cat, sch, tab, true, true);
      try {
        while (rs.next()) {
          String name = rs.getString("INDEX_NAME");
          String column = rs.getString("COLUMN_NAME");
          if (name == null || column == null || rs.getBoolean("NON_UNIQUE")) {
            continue;
          }
          java.util.TreeMap<Integer, String> list = indexes.get(name);
          if (list == null) {
            list = new java.util.TreeMap<Integer, String>();
            indexes.put(name, list);
          }
          // kolejnosc kolumn wg ORDINAL_POSITION, nie wg kolejnosci wierszy sterownika
          list.put(Integer.valueOf(rs.getInt("ORDINAL_POSITION")), column);
        }
      } finally {
        rs.close();
      }
    } catch (SQLException ex) {
      return null;
    }
    for (java.util.TreeMap<Integer, String> index : indexes.values()) {
      List<String> cols = new ArrayList<String>(index.values());
      boolean ok = true;
      for (String c : cols) {
        if (!Boolean.TRUE.equals(notNull.get(c.toUpperCase(Locale.ROOT)))) {
          ok = false;
        }
      }
      if (ok) {
        return cols.toArray(new String[cols.size()]);
      }
    }
    return null;
  }

  /** Kolumny klucza wg nazw pol wyniku albo null, gdy ktorejs brak w wyniku */
  private String[] inQuery(String[] key) {
    if (key == null || key.length == 0) {
      return null;
    }
    String[] result = new String[key.length];
    for (int i = 0; i < key.length; i++) {
      QueryField f = getQuery().findFieldByName(key[i]);
      if (f == null) {
        return null;
      }
      result[i] = f.getFieldName();
    }
    return result;
  }

  private static String join(String[] list) {
    StringBuilder sb = new StringBuilder();
    for (String s : list) {
      sb.append(sb.length() > 0 ? ", " : "").append(s);
    }
    return sb.toString();
  }

  // ------------------------------------------------------------ nawigacja

  private CacheRecord record(int row) {
    if (row < 0 || !getQuery().isActive()) {
      return null;
    }
    try {
      if (row >= getQuery().getRecordCount()) {
        return null;
      }
      return getQuery().getRecord(row);
    } catch (Exception ex) {
      ExceptionUtil.processException(ex);
      return null;
    }
  }

  private void moveTo(int row) {
    if (!getQuery().isActive()) {
      return;
    }
    int count = table.getRowCount();
    if (count == 0) {
      return;
    }
    row = Math.max(0, Math.min(row, count - 1));
    int col = Math.max(0, table.getSelectedColumn());
    table.changeSelection(row, col, false, false);
  }

  private void last() {
    if (!getQuery().isActive()) {
      return;
    }
    try {
      if (!getQuery().isFlushed()) {
        getQuery().flushAll();
      }
    } catch (Exception ex) {
      ExceptionUtil.processException(ex);
    }
    moveTo(getQuery().getRecordCount() - 1);
  }

  /** Zmiana wiersza: zapis zmian poprzedniego (blad - powrot do niego) */
  private void rowChanged() {
    if (moving) {
      updateActions();
      return;
    }
    if (editing) {
      int row = table.getSelectedRow();
      if (row != currentRow) {
        if (current != null && (current.isChanged() || current == inserted)) {
          final int back = currentRow;
          if (!post()) {
            SwingUtilities.invokeLater(new Runnable() {
              public void run() {
                moving = true;
                try {
                  table.changeSelection(back, Math.max(0, table.getSelectedColumn()), false, false);
                } finally {
                  moving = false;
                }
              }
            });
            return;
          }
          row = table.getSelectedRow();
        }
        currentRow = row;
        current = record(row);
      }
    }
    updateActions();
  }

  private void stopCellEditing(boolean cancel) {
    if (table.isEditing() && table.getCellEditor() != null) {
      if (cancel) {
        table.getCellEditor().cancelCellEditing();
      } else if (!table.getCellEditor().stopCellEditing()) {
        table.getCellEditor().cancelCellEditing();
      }
    }
  }

  // ------------------------------------------------------------ zmiany

  public void insert() {
    if (!editing && !setEditing(true)) {
      return;
    }
    if (!post()) {
      return;
    }
    try {
      if (!getQuery().isFlushed()) {
        getQuery().flushAll();
      }
      CacheRecord r = new CacheRecord();
      for (int i = 0; i < getQuery().getFieldCount(); i++) {
        r.add();
      }
      getQuery().append(r);
      ((QueryTableModel) table.getModel()).reset();
      inserted = r;
      current = r;
      currentRow = r.getIndex();
      moving = true;
      try {
        table.changeSelection(currentRow, Math.max(0, table.getSelectedColumn()), false, false);
      } finally {
        moving = false;
      }
      table.requestFocusInWindow();
    } catch (Exception ex) {
      error(ex);
    }
    updateActions();
  }

  public void delete() {
    if (!editing) {
      return;
    }
    stopCellEditing(true);
    int row = table.getSelectedRow();
    CacheRecord r = record(row);
    if (r == null) {
      return;
    }
    try {
      if (r == inserted) {
        removeFromQuery(r);
        inserted = null;
      } else {
        if (!confirmDelete()) {
          return;
        }
        List<Object[]> params = new ArrayList<Object[]>();
        StringBuilder sql = new StringBuilder("DELETE FROM ").append(targetText).append(" WHERE ");
        StringBuilder lit = new StringBuilder("DELETE FROM ").append(targetText).append(" WHERE ");
        where(r, sql, lit, params);
        execute(sql.toString(), params);
        addScript(lit.toString());
        removeFromQuery(r);
      }
      current = null;
      currentRow = -1;
      if (table.getRowCount() > 0) {
        moving = true;
        try {
          moveTo(Math.min(row, table.getRowCount() - 1));
        } finally {
          moving = false;
        }
        currentRow = table.getSelectedRow();
        current = record(currentRow);
      }
    } catch (Exception ex) {
      error(ex);
    }
    updateActions();
  }

  private void removeFromQuery(CacheRecord r) throws Exception {
    getQuery().delete(r);
    ((QueryTableModel) table.getModel()).reset();
    ((QueryTableModel) table.getModel()).fireTableDataChanged();
  }

  /** Zapisuje zmiany biezacego wiersza w bazie; false - blad (komunikat pokazany) */
  public boolean post() {
    stopCellEditing(false);
    if (!editing || current == null) {
      return true;
    }
    CacheRecord r = current;
    boolean isNew = r == inserted;
    if (!isNew && !r.isChanged()) {
      return true;
    }
    try {
      List<Object[]> params = new ArrayList<Object[]>();
      StringBuilder sql = new StringBuilder();
      StringBuilder lit = new StringBuilder();
      if (isNew) {
        StringBuilder cols = new StringBuilder();
        StringBuilder vals = new StringBuilder();
        StringBuilder lits = new StringBuilder();
        for (int i = 0; i < getQuery().getFieldCount(); i++) {
          QueryField f = getQuery().getField(i);
          String column = tableColumns.get(f.getFieldName().toUpperCase(Locale.ROOT));
          Variant v = r.getField(i).getValue();
          if (column == null || v == null || v.isNullValue()) {
            continue;
          }
          String sep = cols.length() > 0 ? ", " : "";
          cols.append(sep).append(quote(column));
          vals.append(sep).append(param(params, f, v));
          lits.append(sep).append(literal(f, v));
        }
        if (cols.length() == 0) {
          // pusty nowy wiersz - nic do zapisania
          removeFromQuery(r);
          inserted = null;
          current = null;
          currentRow = -1;
          updateActions();
          return true;
        }
        sql.append("INSERT INTO ").append(targetText).append(" (").append(cols).append(") VALUES (").append(vals).append(')');
        lit.append("INSERT INTO ").append(targetText).append(" (").append(cols).append(") VALUES (").append(lits).append(')');
      } else {
        StringBuilder set = new StringBuilder();
        StringBuilder setLit = new StringBuilder();
        for (int i = 0; i < getQuery().getFieldCount(); i++) {
          CacheField cf = r.getField(i);
          if (!cf.isChanged()) {
            continue;
          }
          QueryField f = getQuery().getField(i);
          String column = tableColumns.get(f.getFieldName().toUpperCase(Locale.ROOT));
          if (column == null) {
            continue;
          }
          String sep = set.length() > 0 ? ", " : "";
          set.append(sep).append(quote(column)).append(" = ").append(param(params, f, cf.getValue()));
          setLit.append(sep).append(quote(column)).append(" = ").append(literal(f, cf.getValue()));
        }
        if (set.length() == 0) {
          undo(r);
          table.repaint();
          return true;
        }
        sql.append("UPDATE ").append(targetText).append(" SET ").append(set).append(" WHERE ");
        lit.append("UPDATE ").append(targetText).append(" SET ").append(setLit).append(" WHERE ");
        where(r, sql, lit, params);
      }
      execute(sql.toString(), params);
      addScript(lit.toString());
      getQuery().update(r);
      inserted = null;
      table.repaint();
      updateActions();
      return true;
    } catch (Exception ex) {
      error(ex);
      return false;
    }
  }

  /** Warunek klucza - wartosci sprzed zmian */
  private void where(CacheRecord r, StringBuilder sql, StringBuilder lit, List<Object[]> params) throws Exception {
    for (int k = 0; k < keyColumns.length; k++) {
      QueryField f = getQuery().findFieldByName(keyColumns[k]);
      CacheField cf = r.getField(f.getIndex() - 1);
      Variant v = cf.getOldValue() != null && cf.isChanged() ? cf.getOldValue() : cf.getValue();
      // nazwa kolumny jak w tabeli (wynik moze miec inna wielkosc liter); ROWID - jak w wyniku
      String base = tableColumns.get(keyColumns[k].toUpperCase(Locale.ROOT));
      String name = quote(base != null ? base : keyColumns[k]);
      String and = k > 0 ? " AND " : "";
      if (v == null || v.isNullValue()) {
        sql.append(and).append(name).append(" IS NULL");
        lit.append(and).append(name).append(" IS NULL");
      } else {
        sql.append(and).append(name).append(" = ").append(param(params, f, v));
        lit.append(and).append(name).append(" = ").append(literal(f, v));
      }
    }
  }

  private String quote(String column) {
    return getDatabase().quoteName(column);
  }

  private static String param(List<Object[]> params, QueryField f, Variant v) throws Exception {
    String name = "P" + (params.size() + 1);
    if (f.getDataType() == java.sql.Types.ROWID && v != null && !v.isNullValue()) {
      // ROWID w Variant to bajty - do bazy jako tekst (Oracle zamienia niejawnie)
      params.add(new Object[] {name, new Variant(v.getString()), Integer.valueOf(java.sql.Types.VARCHAR)});
    } else {
      params.add(new Object[] {name, v, Integer.valueOf(SQLUtil.variantToSqlType(f.getVariantType()))});
    }
    return ":" + name;
  }

  private String literal(QueryField f, Variant v) throws Exception {
    if (v == null || v.isNullValue()) {
      return "NULL";
    }
    if (f.getDataType() == java.sql.Types.ROWID) {
      return SqlLiterals.string(dialect, v.getString());
    }
    return SqlLiterals.literal(dialect, f.getDataType(), f.getDataTypeName(), SqlLiterals.value(v.getValue()));
  }

  private void execute(String sql, List<Object[]> params) throws Exception {
    // parametry jak w Command (konwersje Variant), ale zawsze PreparedStatement - prepareCall
    // nie dziala np. w SQLite
    Command command = getDatabase().createCommand();
    command.setSqlText(sql);
    for (Object[] p : params) {
      command.paramByName((String) p[0]).setValue(p[1], ((Integer) p[2]).intValue());
    }
    int count;
    PreparedStatement ps = getDatabase().getConnection().prepareStatement(command.getPreparedSqlText());
    try {
      command.getParameterList().bindParameters(ps);
      count = ps.executeUpdate();
    } finally {
      ps.close();
    }
    if (count == 0) {
      throw new SQLException(stringManager.getString("TableEditor-no-row"));
    }
  }

  /** Przywraca wartosci sprzed zmian; CacheField.cancel() nie zdejmuje znacznika zmiany - apply() go zdejmuje */
  private static void undo(CacheRecord r) {
    r.cancelUpdates();
    r.applyUpdates();
  }

  public void cancel() {
    stopCellEditing(true);
    if (current == null) {
      return;
    }
    try {
      if (current == inserted) {
        CacheRecord r = current;
        inserted = null;
        current = null;
        currentRow = -1;
        removeFromQuery(r);
        currentRow = table.getSelectedRow();
        current = record(currentRow);
      } else {
        undo(current);
        ((QueryTableModel) table.getModel()).reset();
        table.repaint();
      }
    } catch (Exception ex) {
      error(ex);
    }
    updateActions();
  }

  private void error(Exception ex) {
    ExceptionUtil.processException(ex);
    showMessage(ex.getMessage(), MessageBox.ERROR);
  }

  /** Pytanie o usuniecie wiersza (testy nadpisuja) */
  protected boolean confirmDelete() {
    return MessageBox.show(owner, stringManager.getString("TableEditor-title"), stringManager.getString("TableEditor-delete-q"), ModalResult.YESNO, MessageBox.QUESTION) == ModalResult.YES;
  }

  /** Komunikat dla uzytkownika (testy nadpisuja) */
  protected void showMessage(String message, int type) {
    MessageBox.show(owner, stringManager.getString("TableEditor-title"), message, ModalResult.OK, type);
  }

  // ------------------------------------------------------------ skrypt

  private void addScript(String statement) {
    if (!targetText.equals(scriptTarget)) {
      if (script.length() > 0) {
        script.append('\n');
      }
      script.append("-- ").append(targetText).append('\n');
      scriptTarget = targetText;
    }
    script.append(statement).append(";\n");
    updateActions();
  }

  public String getScript() {
    return script.toString();
  }

  private void showScript() {
    Window w = owner == null ? null : SwingUtilities.getWindowAncestor(owner);
    final JDialog dialog = new JDialog(w, stringManager.getString("TableEditor-script-title"));
    dialog.setModal(true);
    final JTextArea text = new JTextArea(script.toString());
    text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
    text.setEditable(false);
    if (script.length() == 0) {
      text.setText(stringManager.getString("TableEditor-script-empty"));
    }
    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
    JButton copy = new JButton(stringManager.getString("TableEditor-script-copy"));
    copy.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(script.toString()), null);
      }
    });
    JButton clear = new JButton(stringManager.getString("TableEditor-script-clear"));
    clear.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        script.setLength(0);
        scriptTarget = null;
        text.setText("");
        updateActions();
      }
    });
    JButton close = new JButton(stringManager.getString("TableEditor-script-close"));
    close.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        dialog.dispose();
      }
    });
    copy.setEnabled(script.length() > 0);
    buttons.add(copy);
    buttons.add(clear);
    buttons.add(close);
    JPanel content = new JPanel(new BorderLayout(0, 4));
    content.setBorder(BorderFactory.createEmptyBorder(6, 6, 0, 6));
    content.add(new JScrollPane(text), BorderLayout.CENTER);
    if (!getDatabase().isAutoCommit() && script.length() > 0) {
      content.add(new javax.swing.JLabel(stringManager.getString("TableEditor-script-no-autocommit")), BorderLayout.NORTH);
    }
    dialog.getContentPane().add(content, BorderLayout.CENTER);
    dialog.getContentPane().add(buttons, BorderLayout.SOUTH);
    SwingUtil.addAction(dialog.getRootPane(), "close", new javax.swing.AbstractAction() {
      public void actionPerformed(ActionEvent e) {
        dialog.dispose();
      }
    });
    dialog.getRootPane().getInputMap(javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "close");
    dialog.setSize(720, 420);
    dialog.setLocationRelativeTo(w);
    dialog.setVisible(true);
  }

  // ------------------------------------------------------------ stan akcji

  private void updateActions() {
    boolean active = getQuery().isActive();
    int row = table.getSelectedRow();
    int count = active ? table.getRowCount() : 0;
    cmEdit.setEnabled(active);
    cmFirst.setEnabled(active && count > 0 && row != 0);
    cmPrior.setEnabled(active && row > 0);
    cmNext.setEnabled(active && row < count - 1);
    cmLast.setEnabled(active && count > 0);
    cmInsert.setEnabled(active && editing);
    cmDelete.setEnabled(active && editing && row >= 0);
    cmPost.setEnabled(active && editing);
    cmCancel.setEnabled(active && editing);
    cmScript.setEnabled(true);
    cmEdit.setTooltip(stringManager.getString(editing ? "TableEditor-edit-off-hint" : "TableEditor-edit-hint")
      + (sqlTargetError != null ? " - " + sqlTargetError : ""));
    for (AbstractButton b : editButtons) {
      b.setSelected(editing);
    }
  }
}

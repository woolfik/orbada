package pl.mpak.orbada.datamove.schema;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.KeyEvent;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.ListSelectionListener;
import javax.swing.table.AbstractTableModel;
import pl.mpak.orbada.core.Application;
import pl.mpak.orbada.datamove.OrbadaDataMovePlugin;
import pl.mpak.orbada.datamove.compare.DataCompare;
import pl.mpak.orbada.gui.comps.OrbadaSyntaxTextArea;
import pl.mpak.orbada.plugins.ISettings;
import pl.mpak.sky.gui.swing.SwingUtil;
import pl.mpak.sky.gui.swing.comp.TextField;
import pl.mpak.usedb.core.Database;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/**
 * ORBADA (I1): okno "Porownaj schematy" - schemat zrodlowy (wzorzec, w Oracle takze przez dblink) i docelowy,
 * rodzaje obiektow, lista roznic z podgladem DDL obu stron, skrypt z zaznaczonych roznic.
 */
public class SchemaCompareDialog extends JDialog {

  private static final long serialVersionUID = 1L;

  private final static StringManager stringManager = StringManagerFactory.getStringManager(OrbadaDataMovePlugin.class);

  static String msg(String key, Object... args) {
    return args.length == 0 ? stringManager.getString(key) : stringManager.getString(key, args);
  }

  /** Odbiorca gotowego skryptu (nowa zawartosc edytora SQL) */
  public interface Target {
    void open(String script);
  }

  private final Database database;
  private final Target target;
  private final ISettings settings;
  private List<SchemaCompare.Difference> diffs = new ArrayList<SchemaCompare.Difference>();
  private SchemaModel.Schema source;
  private SchemaModel.Schema destination;
  private SchemaLoader running;
  private int taskNo;
  private boolean oracle;
  private boolean filling;

  private final JComboBox<String> sourceSchema = new JComboBox<String>();
  private final JComboBox<String> dblink = new JComboBox<String>();
  private final JLabel dblinkLabel = new JLabel(msg("scd-dblink") + ":");
  private final TextField targetSchema = new TextField();
  private final TextField mask = new TextField();
  private final JCheckBox tables = new JCheckBox(msg("scd-tables"), true);
  private final JCheckBox sequences = new JCheckBox(msg("scd-sequences"), true);
  private final JCheckBox views = new JCheckBox(msg("scd-views"), true);
  private final JCheckBox code = new JCheckBox(msg("scd-code"), true);
  private final JButton compare = new JButton(msg("scd-compare"));
  private final DiffModel diffModel = new DiffModel();
  private final JTable table = new JTable(diffModel);
  private final OrbadaSyntaxTextArea sourceDdl = new OrbadaSyntaxTextArea();
  private final OrbadaSyntaxTextArea targetDdl = new OrbadaSyntaxTextArea();
  private final OrbadaSyntaxTextArea script = new OrbadaSyntaxTextArea();
  private final JTabbedPane tabs = new JTabbedPane();
  private final JLabel status = new JLabel(" ");
  private final JButton selectAll = new JButton(msg("scd-select-all"));
  private final JButton selectNone = new JButton(msg("scd-select-none"));
  private final JButton open = new JButton(msg("scd-open"));
  private final JButton copy = new JButton(msg("scd-copy"));
  private final JButton close = new JButton(msg("scd-close"));

  public SchemaCompareDialog(Database database, Target target) {
    super(SwingUtil.getRootFrame(), msg("scd-title"), true);
    this.database = database;
    this.target = target;
    settings = Application.get().getSettings("schema-compare-dialog");
    init();
    loadLists(true);
  }

  private void init() {
    sourceSchema.setEditable(true);
    dblink.setEditable(true);
    JPanel form = new JPanel(new GridBagLayout());
    form.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
    row(form, 0, 0, new JLabel(msg("scd-source") + ":"), sourceSchema);
    row(form, 0, 2, dblinkLabel, dblink);
    row(form, 1, 0, new JLabel(msg("scd-target") + ":"), targetSchema);
    mask.setToolTipText(msg("scd-mask-hint"));
    row(form, 1, 2, new JLabel(msg("scd-mask") + ":"), mask);
    JPanel checks = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
    checks.add(compare);
    checks.add(new JLabel("    "));
    checks.add(tables);
    checks.add(sequences);
    checks.add(views);
    checks.add(code);
    GridBagConstraints gc = new GridBagConstraints();
    gc.gridy = 2;
    gc.gridx = 1;
    gc.gridwidth = 3;
    gc.anchor = GridBagConstraints.WEST;
    gc.insets = new Insets(2, 2, 2, 2);
    form.add(checks, gc);

    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
    int[] widths = {40, 110, 220, 110, 400};
    for (int i = 0; i < widths.length; i++) {
      table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
    }
    table.getColumnModel().getColumn(0).setMaxWidth(60);
    sourceDdl.setDatabase(database);
    targetDdl.setDatabase(database);
    script.setDatabase(database);
    sourceDdl.getEditorArea().setEditable(false);
    targetDdl.getEditorArea().setEditable(false);
    JPanel sourcePanel = new JPanel(new BorderLayout());
    sourcePanel.add(new JLabel(msg("scd-source-ddl")), BorderLayout.NORTH);
    sourcePanel.add(sourceDdl, BorderLayout.CENTER);
    JPanel targetPanel = new JPanel(new BorderLayout());
    targetPanel.add(new JLabel(msg("scd-target-ddl")), BorderLayout.NORTH);
    targetPanel.add(targetDdl, BorderLayout.CENTER);
    JSplitPane ddlSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, sourcePanel, targetPanel);
    ddlSplit.setResizeWeight(0.5);
    JPanel listPanel = new JPanel(new BorderLayout());
    listPanel.add(new JScrollPane(table), BorderLayout.CENTER);
    JPanel listButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
    listButtons.add(selectAll);
    listButtons.add(selectNone);
    listPanel.add(listButtons, BorderLayout.SOUTH);
    JSplitPane diffSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, listPanel, ddlSplit);
    diffSplit.setResizeWeight(0.6);
    tabs.addTab(msg("scd-tab-diffs"), diffSplit);
    tabs.addTab(msg("scd-tab-script"), script);

    JPanel bottom = new JPanel(new BorderLayout());
    bottom.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));
    bottom.add(status, BorderLayout.CENTER);
    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
    buttons.add(open);
    buttons.add(copy);
    buttons.add(close);
    bottom.add(buttons, BorderLayout.EAST);

    getContentPane().setLayout(new BorderLayout());
    getContentPane().add(form, BorderLayout.NORTH);
    getContentPane().add(tabs, BorderLayout.CENTER);
    getContentPane().add(bottom, BorderLayout.SOUTH);

    tables.setSelected(settings.getValue("tables", true));
    sequences.setSelected(settings.getValue("sequences", true));
    views.setSelected(settings.getValue("views", true));
    code.setSelected(settings.getValue("code", true));
    mask.setText(settings.getValue("mask", ""));

    table.getSelectionModel().addListSelectionListener(new ListSelectionListener() {
      public void valueChanged(ListSelectionEvent e) {
        if (!e.getValueIsAdjusting()) {
          showDdl();
        }
      }
    });
    dblink.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        if (!filling && "comboBoxChanged".equals(e.getActionCommand())) {
          loadLists(false);
        }
      }
    });
    compare.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        if (running != null) {
          running.cancel();
        } else {
          compare();
        }
      }
    });
    selectAll.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        select(true);
      }
    });
    selectNone.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        select(false);
      }
    });
    open.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        target.open(script.getText());
        dispose();
      }
    });
    copy.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(script.getText()), null);
        status.setText(msg("scd-copied"));
      }
    });
    close.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        dispose();
      }
    });
    getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "close");
    getRootPane().getActionMap().put("close", new AbstractAction() {
      private static final long serialVersionUID = 1L;
      public void actionPerformed(ActionEvent e) {
        dispose();
      }
    });
    setSize(settings.getValue("width", 1000L).intValue(), settings.getValue("height", 760L).intValue());
    setLocationRelativeTo(getOwner());
    enableScript(false);
  }

  private static void row(JPanel form, int y, int x, JComponent label, JComponent field) {
    GridBagConstraints gc = new GridBagConstraints();
    gc.gridy = y;
    gc.gridx = x;
    gc.insets = new Insets(2, 2, 2, 2);
    gc.anchor = GridBagConstraints.EAST;
    form.add(label, gc);
    gc.gridx = x + 1;
    gc.weightx = 1;
    gc.fill = GridBagConstraints.HORIZONTAL;
    gc.anchor = GridBagConstraints.WEST;
    form.add(field, gc);
  }

  private void enableScript(boolean enabled) {
    open.setEnabled(enabled);
    copy.setEnabled(enabled);
  }

  private String text(JComboBox<String> combo) {
    Object o = combo.isEditable() ? combo.getEditor().getItem() : combo.getSelectedItem();
    return o == null ? "" : o.toString().trim();
  }

  /** Listy schematow i dblinkow w tle; first - takze dblinki i biezacy schemat */
  private void loadLists(final boolean first) {
    final String link = first ? "" : text(dblink);
    Thread thread = new Thread(new Runnable() {
      public void run() {
        boolean isOracle = false;
        String schema = null;
        List<String> links = new ArrayList<String>();
        List<String> schemas = new ArrayList<String>();
        try {
          java.sql.Connection conn = database.getConnection();
          isOracle = SchemaLoader.isOracle(conn);
          if (first) {
            schema = SchemaLoader.currentSchema(conn);
            links = SchemaLoader.dblinks(conn);
          }
          schemas = SchemaLoader.schemaNames(conn, link);
        } catch (Throwable ex) {
          // listy puste - nazwy mozna wpisac
        }
        final boolean o = isOracle;
        final String s = schema;
        final List<String> l = links;
        final List<String> names = schemas;
        SwingUtilities.invokeLater(new Runnable() {
          public void run() {
            if (!isDisplayable()) {
              return;
            }
            filling = true;
            try {
              fill(first, o, s, l, names);
            } finally {
              filling = false;
            }
            status.setText(msg("scd-choose"));
          }
        });
      }
    }, "orbada-schema-lists");
    thread.setDaemon(true);
    thread.start();
  }

  private void fill(boolean first, boolean o, String s, List<String> l, List<String> names) {
    String current = text(sourceSchema);
    if (first) {
      oracle = o;
      dblink.setVisible(o);
      dblinkLabel.setVisible(o);
      targetSchema.setText(s == null ? "" : s);
      dblink.addItem("");
      for (String x : l) {
        dblink.addItem(x);
      }
      String saved = o ? settings.getValue("dblink", "") : "";
      dblink.setSelectedItem(saved);
      if (saved.length() > 0) {
        // lista schematow po drugiej stronie zapamietanego dblinka
        SwingUtilities.invokeLater(new Runnable() {
          public void run() {
            loadLists(false);
          }
        });
      }
    }
    sourceSchema.removeAllItems();
    for (String x : names) {
      sourceSchema.addItem(x);
    }
    String keep = current.length() > 0 ? current : settings.getValue("source", "");
    sourceSchema.getEditor().setItem(keep);
    sourceSchema.setSelectedItem(keep);
  }

  private void compare() {
    final String src = text(sourceSchema);
    final String link = oracle ? text(dblink) : "";
    final String dst = targetSchema.getText().trim();
    if (src.length() == 0 || dst.length() == 0) {
      status.setText(msg("scd-choose"));
      return;
    }
    final SchemaLoader.Options o = new SchemaLoader.Options();
    o.tables = tables.isSelected();
    o.sequences = sequences.isSelected();
    o.views = views.isSelected();
    o.code = code.isSelected();
    o.mask = mask.getText();
    final int no = ++taskNo;
    final SchemaLoader loader = new SchemaLoader();
    running = loader;
    diffs = new ArrayList<SchemaCompare.Difference>();
    diffModel.fireTableDataChanged();
    script.setText("");
    sourceDdl.setText("");
    targetDdl.setText("");
    enableScript(false);
    compare.setText(msg("scd-cancel"));
    status.setText(msg("scd-comparing"));
    Thread thread = new Thread(new Runnable() {
      public void run() {
        List<SchemaCompare.Difference> result = null;
        SchemaModel.Schema s = null;
        SchemaModel.Schema t = null;
        String error = null;
        try {
          s = loader.load(database.getConnection(), src, link, o);
          t = loader.load(database.getConnection(), dst, null, o);
          result = SchemaCompare.compare(s, t, new SchemaDdl(DataCompare.Dialect.of(database.getConnection())));
        } catch (Throwable ex) {
          error = ex.getMessage() == null ? ex.toString() : ex.getMessage();
        }
        final List<SchemaCompare.Difference> done = result;
        final SchemaModel.Schema ss = s;
        final SchemaModel.Schema ts = t;
        final String text = error;
        SwingUtilities.invokeLater(new Runnable() {
          public void run() {
            if (running == loader) {
              running = null;
            }
            if (!isDisplayable()) {
              return;
            }
            compare.setText(msg("scd-compare"));
            if (no != taskNo) {
              return;
            }
            if (done == null) {
              status.setText(text);
              return;
            }
            source = ss;
            destination = ts;
            diffs = done;
            diffModel.fireTableDataChanged();
            generate();
          }
        });
      }
    }, "orbada-schema-compare");
    thread.setDaemon(true);
    thread.start();
  }

  private void select(boolean all) {
    for (SchemaCompare.Difference d : diffs) {
      d.selected = all;
    }
    diffModel.fireTableDataChanged();
    generate();
  }

  private void showDdl() {
    int row = table.getSelectedRow();
    SchemaCompare.Difference d = row < 0 || row >= diffs.size() ? null : diffs.get(row);
    sourceDdl.setText(d == null || d.sourceDdl == null ? "" : d.sourceDdl);
    targetDdl.setText(d == null || d.targetDdl == null ? "" : d.targetDdl);
    sourceDdl.getEditorArea().setCaretPosition(0);
    targetDdl.getEditorArea().setCaretPosition(0);
  }

  private void generate() {
    if (source == null || destination == null) {
      return;
    }
    int selected = 0;
    int drops = 0;
    for (SchemaCompare.Difference d : diffs) {
      if (d.selected) {
        selected++;
        if (d.state == SchemaCompare.EXTRA) {
          drops++;
        }
      }
    }
    List<String> header = new ArrayList<String>();
    header.add(msg("scd-h-title", destination.name, source.label()));
    header.add(msg("scd-h-date", new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date())));
    header.add(msg("scd-h-review"));
    if (drops > 0) {
      header.add(msg("scd-h-drops", drops));
    }
    String hidden = hiddenText();
    if (hidden != null) {
      header.add(msg("scd-hidden", hidden));
    }
    script.setText(SchemaCompare.script(diffs, header));
    script.getEditorArea().setCaretPosition(0);
    enableScript(selected > 0);
    String text = diffs.isEmpty() ? msg("scd-same") : msg("scd-summary", diffs.size(), selected);
    if (hidden != null) {
      text = text + " " + msg("scd-hidden", hidden);
    }
    status.setText(text);
  }

  private String hiddenText() {
    java.util.Set<String> hidden = new java.util.TreeSet<String>(source.hiddenCode);
    hidden.addAll(destination.hiddenCode);
    if (hidden.isEmpty() || !code.isSelected()) {
      return null;
    }
    StringBuilder sb = new StringBuilder();
    for (String h : hidden) {
      sb.append(sb.length() > 0 ? ", " : "").append(h);
    }
    return sb.toString();
  }

  @Override
  public void dispose() {
    taskNo++;
    SchemaLoader loader = running;
    if (loader != null) {
      loader.cancel();
    }
    settings.setValue("width", (long) getWidth());
    settings.setValue("height", (long) getHeight());
    settings.setValue("tables", tables.isSelected());
    settings.setValue("sequences", sequences.isSelected());
    settings.setValue("views", views.isSelected());
    settings.setValue("code", code.isSelected());
    settings.setValue("mask", mask.getText());
    settings.setValue("source", text(sourceSchema));
    settings.setValue("dblink", text(dblink));
    settings.store();
    super.dispose();
  }

  /** Lista roznic: uwzglednij, rodzaj, obiekt, stan, szczegoly */
  private class DiffModel extends AbstractTableModel {

    private static final long serialVersionUID = 1L;

    public int getRowCount() {
      return diffs.size();
    }

    public int getColumnCount() {
      return 5;
    }

    @Override
    public String getColumnName(int column) {
      return msg(new String[] {"scd-col-use", "scd-col-type", "scd-col-object", "scd-col-state", "scd-col-detail"}[column]);
    }

    @Override
    public Class<?> getColumnClass(int column) {
      return column == 0 ? Boolean.class : String.class;
    }

    @Override
    public boolean isCellEditable(int row, int column) {
      return column == 0;
    }

    @Override
    public void setValueAt(Object value, int row, int column) {
      if (column == 0) {
        diffs.get(row).selected = Boolean.TRUE.equals(value);
        generate();
      }
    }

    public Object getValueAt(int row, int column) {
      SchemaCompare.Difference d = diffs.get(row);
      switch (column) {
        case 0:
          return Boolean.valueOf(d.selected);
        case 1:
          return d.type;
        case 2:
          return d.objectName();
        case 3:
          return msg(d.state == SchemaCompare.MISSING ? "scd-missing" : d.state == SchemaCompare.EXTRA ? "scd-extra" : "scd-changed");
        default:
          return d.detail == null ? "" : d.detail;
      }
    }
  }

}

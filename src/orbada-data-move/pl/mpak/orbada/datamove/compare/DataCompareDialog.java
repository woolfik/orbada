package pl.mpak.orbada.datamove.compare;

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
import java.util.ArrayList;
import java.util.List;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.ListSelectionListener;
import javax.swing.table.AbstractTableModel;
import pl.mpak.orbada.core.Application;
import pl.mpak.orbada.datamove.OrbadaDataMovePlugin;
import pl.mpak.orbada.gui.comps.OrbadaSyntaxTextArea;
import pl.mpak.orbada.plugins.ISettings;
import pl.mpak.sky.gui.swing.SwingUtil;
import pl.mpak.sky.gui.swing.comp.TextField;
import pl.mpak.usedb.core.Database;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/**
 * ORBADA (I2): okno "Porownaj dane" - zapytanie zrodlowe (pod kursorem), tabela docelowa z warunkiem, klucz,
 * lista roznic i skrypt wyrownujacy (DataCompare). Struktura i porownanie w tle.
 */
public class DataCompareDialog extends JDialog {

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
  private final String query;
  private final Target target;
  private final ISettings settings;
  private DataCompare.Structure structure;
  private DataCompare.Result result;
  private DataCompare running;
  private boolean filling;
  private int taskNo;

  private final JTextArea source = new JTextArea(3, 40);
  private final TextField table = new TextField();
  private final JButton load = new JButton(msg("dcd-load"));
  private final TextField where = new TextField();
  private final DefaultListModel<String> keyModel = new DefaultListModel<String>();
  private final JList<String> key = new JList<String>(keyModel);
  private final JCheckBox insert = new JCheckBox(msg("dcd-insert"), true);
  private final JCheckBox update = new JCheckBox(msg("dcd-update"), true);
  private final JCheckBox delete = new JCheckBox(msg("dcd-delete"), false);
  private final JButton compare = new JButton(msg("dcd-compare"));
  private final DiffModel diffModel = new DiffModel();
  private final JTable diffs = new JTable(diffModel);
  private final OrbadaSyntaxTextArea code = new OrbadaSyntaxTextArea();
  private final JTabbedPane tabs = new JTabbedPane();
  private final JLabel status = new JLabel(" ");
  private final JButton open = new JButton(msg("dcd-open"));
  private final JButton copy = new JButton(msg("dcd-copy"));
  private final JButton close = new JButton(msg("dcd-close"));

  public DataCompareDialog(Database database, String query, Target target) {
    super(SwingUtil.getRootFrame(), msg("dcd-title"), true);
    this.database = database;
    this.query = DataCompare.cleanQuery(query);
    this.target = target;
    settings = Application.get().getSettings("data-compare-dialog");
    init();
    source.setText(this.query);
    source.setCaretPosition(0);
    String t = DataCompare.guessTable(this.query);
    table.setText(t == null ? "" : t);
    if (t != null) {
      load();
    } else {
      status.setText(msg("dcd-enter-table"));
    }
  }

  private void init() {
    source.setEditable(false);
    source.setLineWrap(false);
    JPanel form = new JPanel(new GridBagLayout());
    form.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
    row(form, 0, "dcd-source", new JScrollPane(source));
    JPanel tablePanel = new JPanel(new BorderLayout(4, 0));
    tablePanel.add(table, BorderLayout.CENTER);
    tablePanel.add(load, BorderLayout.EAST);
    row(form, 1, "dcd-target", tablePanel);
    where.setToolTipText(msg("dcd-where-hint"));
    row(form, 2, "dcd-where", where);
    key.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
    key.setVisibleRowCount(4);
    key.setToolTipText(msg("dcd-key-hint"));
    row(form, 3, "dcd-key", new JScrollPane(key));
    JPanel checks = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
    checks.add(compare);
    checks.add(new JLabel("    "));
    checks.add(insert);
    checks.add(update);
    checks.add(delete);
    row(form, 4, null, checks);

    diffs.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
    diffs.getColumnModel().getColumn(0).setPreferredWidth(110);
    diffs.getColumnModel().getColumn(1).setPreferredWidth(220);
    diffs.getColumnModel().getColumn(2).setPreferredWidth(500);
    code.setDatabase(database);
    tabs.addTab(msg("dcd-tab-diffs"), new JScrollPane(diffs));
    tabs.addTab(msg("dcd-tab-script"), code);

    JPanel bottom = new JPanel(new BorderLayout());
    bottom.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));
    bottom.add(status, BorderLayout.CENTER);
    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
    buttons.add(open);
    buttons.add(copy);
    buttons.add(close);
    bottom.add(buttons, BorderLayout.EAST);

    JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, form, tabs);
    split.setResizeWeight(0);
    split.setBorder(null);
    getContentPane().setLayout(new BorderLayout());
    getContentPane().add(split, BorderLayout.CENTER);
    getContentPane().add(bottom, BorderLayout.SOUTH);

    insert.setSelected(settings.getValue("insert", true));
    update.setSelected(settings.getValue("update", true));
    delete.setSelected(settings.getValue("delete", false));
    ActionListener regen = new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        generate();
      }
    };
    insert.addActionListener(regen);
    update.addActionListener(regen);
    delete.addActionListener(regen);
    key.addListSelectionListener(new ListSelectionListener() {
      public void valueChanged(ListSelectionEvent e) {
        if (!e.getValueIsAdjusting() && !filling) {
          clearResult(msg("dcd-press-compare"));
        }
      }
    });
    ActionListener reload = new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        load();
      }
    };
    load.addActionListener(reload);
    table.addActionListener(reload);
    where.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        compare();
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
    open.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        target.open(code.getText());
        dispose();
      }
    });
    copy.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(code.getText()), null);
        status.setText(msg("dcd-copied"));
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
    setSize(settings.getValue("width", 950L).intValue(), settings.getValue("height", 720L).intValue());
    setLocationRelativeTo(getOwner());
    enableCompare(false);
    enableScript(false);
  }

  private static void row(JPanel form, int y, String labelKey, JComponent field) {
    GridBagConstraints gc = new GridBagConstraints();
    gc.gridy = y;
    gc.insets = new Insets(2, 2, 2, 2);
    if (labelKey != null) {
      gc.gridx = 0;
      gc.anchor = GridBagConstraints.NORTHEAST;
      form.add(new JLabel(msg(labelKey) + ":"), gc);
    }
    gc.gridx = 1;
    gc.weightx = 1;
    gc.fill = GridBagConstraints.HORIZONTAL;
    gc.anchor = GridBagConstraints.WEST;
    form.add(field, gc);
  }

  private void enableCompare(boolean enabled) {
    compare.setEnabled(enabled);
    key.setEnabled(enabled);
    where.setEnabled(enabled);
  }

  private void enableScript(boolean enabled) {
    open.setEnabled(enabled);
    copy.setEnabled(enabled);
  }

  private void clearResult(String text) {
    result = null;
    diffModel.fireTableDataChanged();
    code.setText("");
    enableScript(false);
    status.setText(text);
  }

  /** Struktura zrodla i celu w tle; wynik starszego zadania pomijany */
  private void load() {
    final int no = ++taskNo;
    final String name = table.getText().trim();
    structure = null;
    clearResult(msg("dcd-loading"));
    enableCompare(false);
    load.setEnabled(false);
    Thread thread = new Thread(new Runnable() {
      public void run() {
        DataCompare.Structure s = null;
        String error = null;
        try {
          s = DataCompare.load(database.getConnection(), query, name);
        } catch (Throwable ex) {
          error = message(ex);
        }
        final DataCompare.Structure loaded = s;
        final String text = error;
        SwingUtilities.invokeLater(new Runnable() {
          public void run() {
            if (no != taskNo || !isDisplayable()) {
              return;
            }
            load.setEnabled(true);
            structure = loaded;
            if (loaded == null) {
              status.setText(text);
              return;
            }
            filling = true;
            try {
              keyModel.clear();
              for (String c : loaded.common) {
                keyModel.addElement(c);
              }
              for (String c : loaded.defaultKey) {
                int i = loaded.common.indexOf(c);
                key.addSelectionInterval(i, i);
              }
            } finally {
              filling = false;
            }
            enableCompare(!loaded.common.isEmpty());
            if (loaded.common.isEmpty()) {
              status.setText(msg("dcd-no-common"));
            } else if (loaded.defaultKey.isEmpty()) {
              status.setText(msg("dcd-select-key"));
            } else {
              status.setText(msg("dcd-press-compare"));
            }
          }
        });
      }
    }, "orbada-data-compare-load");
    thread.setDaemon(true);
    thread.start();
  }

  private void compare() {
    if (structure == null || running != null) {
      return;
    }
    final DataCompare.Options o = new DataCompare.Options();
    o.key = new ArrayList<String>(key.getSelectedValuesList());
    if (o.key.isEmpty()) {
      status.setText(msg("dcd-select-key"));
      return;
    }
    o.targetWhere = where.getText();
    final int no = ++taskNo;
    final DataCompare.Structure s = structure;
    final DataCompare engine = new DataCompare();
    running = engine;
    clearResult(msg("dcd-comparing"));
    compare.setText(msg("dcd-cancel"));
    load.setEnabled(false);
    key.setEnabled(false);
    where.setEnabled(false);
    Thread thread = new Thread(new Runnable() {
      public void run() {
        DataCompare.Result r = null;
        String error = null;
        try {
          r = engine.compare(database.getConnection(), s, o);
        } catch (Throwable ex) {
          error = message(ex);
        }
        final DataCompare.Result done = r;
        final String text = error;
        SwingUtilities.invokeLater(new Runnable() {
          public void run() {
            if (running == engine) {
              running = null;
            }
            if (!isDisplayable()) {
              return;
            }
            compare.setText(msg("dcd-compare"));
            load.setEnabled(true);
            key.setEnabled(true);
            where.setEnabled(true);
            if (no != taskNo) {
              return;
            }
            if (done == null) {
              status.setText(text);
              return;
            }
            result = done;
            diffModel.fireTableDataChanged();
            generate();
          }
        });
      }
    }, "orbada-data-compare");
    thread.setDaemon(true);
    thread.start();
  }

  private static String message(Throwable ex) {
    return ex.getMessage() == null ? ex.toString() : ex.getMessage();
  }

  private void generate() {
    if (result == null || structure == null) {
      return;
    }
    DataCompare.Result r = result;
    List<String> header = new ArrayList<String>();
    header.add(msg("dcd-h-title", structure.table));
    header.add(msg("dcd-h-source"));
    header.add(structure.query);
    StringBuilder keyText = new StringBuilder();
    for (int i : r.keyIndex) {
      keyText.append(keyText.length() > 0 ? ", " : "").append(r.columns.get(i));
    }
    header.add(msg("dcd-h-key", keyText.toString()));
    if (where.getText().trim().length() > 0) {
      header.add(msg("dcd-h-where", where.getText().trim()));
    }
    header.add(summary(r));
    if (!structure.targetOnly.isEmpty()) {
      header.add(msg("dcd-h-target-only", join(structure.targetOnly)));
    }
    if (r.sourceDuplicates > 0 || r.targetDuplicates > 0) {
      header.add(msg("dcd-h-duplicates", r.sourceDuplicates, r.targetDuplicates));
    }
    String script = DataCompare.script(structure, r, insert.isSelected(), update.isSelected(), delete.isSelected(), header);
    code.setText(script);
    code.getEditorArea().setCaretPosition(0);
    int count = (insert.isSelected() ? r.onlySource : 0) + (update.isSelected() ? r.changed : 0)
      + (delete.isSelected() ? r.onlyTarget : 0);
    enableScript(count > 0);
    String text = summary(r);
    if (r.sourceDuplicates > 0 || r.targetDuplicates > 0) {
      text = text + " " + msg("dcd-duplicates", r.sourceDuplicates, r.targetDuplicates);
    }
    status.setText(text);
  }

  private String summary(DataCompare.Result r) {
    return msg("dcd-summary", r.sourceRows, r.targetRows, r.same, r.changed, r.onlySource, r.onlyTarget);
  }

  private static String join(List<String> list) {
    StringBuilder sb = new StringBuilder();
    for (String s : list) {
      sb.append(sb.length() > 0 ? ", " : "").append(s);
    }
    return sb.toString();
  }

  @Override
  public void dispose() {
    taskNo++;
    DataCompare engine = running;
    if (engine != null) {
      engine.cancel();
    }
    settings.setValue("width", (long) getWidth());
    settings.setValue("height", (long) getHeight());
    settings.setValue("insert", insert.isSelected());
    settings.setValue("update", update.isSelected());
    settings.setValue("delete", delete.isSelected());
    settings.store();
    super.dispose();
  }

  /** Lista roznic: rodzaj, klucz, roznice */
  private class DiffModel extends AbstractTableModel {

    private static final long serialVersionUID = 1L;

    public int getRowCount() {
      return result == null ? 0 : result.diffs.size();
    }

    public int getColumnCount() {
      return 3;
    }

    @Override
    public String getColumnName(int column) {
      return msg(column == 0 ? "dcd-col-kind" : column == 1 ? "dcd-col-key" : "dcd-col-diff");
    }

    public Object getValueAt(int row, int column) {
      DataCompare.Diff d = result.diffs.get(row);
      Object[] values = d.kind == DataCompare.ONLY_TARGET ? d.target : d.source;
      switch (column) {
        case 0:
          return msg(d.kind == DataCompare.ONLY_SOURCE ? "dcd-only-source"
            : d.kind == DataCompare.ONLY_TARGET ? "dcd-only-target" : "dcd-changed");
        case 1:
          return DataCompare.keyDisplay(result, values);
        default:
          return d.kind == DataCompare.CHANGED ? DataCompare.changeDisplay(result, d) : "";
      }
    }
  }

}

package pl.mpak.orbada.datamove.schema;

import java.awt.BorderLayout;
import java.awt.Desktop;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import pl.mpak.orbada.core.Application;
import pl.mpak.orbada.datamove.OrbadaDataMovePlugin;
import pl.mpak.orbada.plugins.ISettings;
import pl.mpak.sky.gui.swing.SwingUtil;
import pl.mpak.sky.gui.swing.comp.TextField;
import pl.mpak.usedb.core.Database;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/**
 * ORBADA (I22): okno "Dokumentacja schematu" - schemat (w Oracle takze przez dblink), maska nazw, rodzaje obiektow,
 * plik HTML; wczytanie i zapis w tle, po zapisaniu opcjonalnie otwarcie w przegladarce.
 */
public class SchemaDocDialog extends JDialog {

  private static final long serialVersionUID = 1L;

  private final static StringManager stringManager = StringManagerFactory.getStringManager(OrbadaDataMovePlugin.class);

  static String msg(String key, Object... args) {
    return args.length == 0 ? stringManager.getString(key) : stringManager.getString(key, args);
  }

  private final Database database;
  private final ISettings settings;
  private SchemaLoader running;
  private boolean oracle;
  private boolean filling;

  private final JComboBox<String> schema = new JComboBox<String>();
  private final JComboBox<String> dblink = new JComboBox<String>();
  private final JLabel dblinkLabel = new JLabel(msg("scd-dblink") + ":");
  private final TextField mask = new TextField();
  private final TextField file = new TextField();
  private final JButton browse = new JButton("...");
  private final JCheckBox tables = new JCheckBox(msg("scd-tables"), true);
  private final JCheckBox sequences = new JCheckBox(msg("scd-sequences"), true);
  private final JCheckBox views = new JCheckBox(msg("scd-views"), true);
  private final JCheckBox code = new JCheckBox(msg("scd-code"), true);
  private final JCheckBox openAfter = new JCheckBox(msg("sdd-open-after"), true);
  private final JLabel status = new JLabel(" ");
  private final JButton generate = new JButton(msg("sdd-generate"));
  private final JButton close = new JButton(msg("scd-close"));

  public SchemaDocDialog(Database database) {
    super(SwingUtil.getRootFrame(), msg("sdd-title"), true);
    this.database = database;
    settings = Application.get().getSettings("schema-doc-dialog");
    init();
    loadLists(true);
  }

  private void init() {
    schema.setEditable(true);
    dblink.setEditable(true);
    JPanel form = new JPanel(new GridBagLayout());
    form.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
    row(form, 0, new JLabel(msg("sdd-schema") + ":"), schema);
    row(form, 1, dblinkLabel, dblink);
    mask.setToolTipText(msg("scd-mask-hint"));
    row(form, 2, new JLabel(msg("scd-mask") + ":"), mask);
    JPanel checks = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
    checks.add(tables);
    checks.add(sequences);
    checks.add(views);
    checks.add(code);
    row(form, 3, new JLabel(msg("sdd-objects") + ":"), checks);
    JPanel filePanel = new JPanel(new BorderLayout(4, 0));
    filePanel.add(file, BorderLayout.CENTER);
    filePanel.add(browse, BorderLayout.EAST);
    row(form, 4, new JLabel(msg("sdd-file") + ":"), filePanel);
    row(form, 5, new JLabel(""), openAfter);

    JPanel bottom = new JPanel(new BorderLayout());
    bottom.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));
    bottom.add(status, BorderLayout.CENTER);
    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
    buttons.add(generate);
    buttons.add(close);
    bottom.add(buttons, BorderLayout.EAST);

    getContentPane().setLayout(new BorderLayout());
    getContentPane().add(form, BorderLayout.CENTER);
    getContentPane().add(bottom, BorderLayout.SOUTH);

    tables.setSelected(settings.getValue("tables", true));
    sequences.setSelected(settings.getValue("sequences", true));
    views.setSelected(settings.getValue("views", true));
    code.setSelected(settings.getValue("code", true));
    openAfter.setSelected(settings.getValue("open-after", true));
    mask.setText(settings.getValue("mask", ""));
    file.setText(settings.getValue("file", ""));

    dblink.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        if (!filling && "comboBoxChanged".equals(e.getActionCommand())) {
          loadLists(false);
        }
      }
    });
    browse.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        chooseFile();
      }
    });
    generate.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        if (running != null) {
          running.cancel();
        } else {
          generate();
        }
      }
    });
    close.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        dispose();
      }
    });
    getRootPane().setDefaultButton(generate);
    getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "close");
    getRootPane().getActionMap().put("close", new AbstractAction() {
      private static final long serialVersionUID = 1L;
      public void actionPerformed(ActionEvent e) {
        dispose();
      }
    });
    pack();
    setSize(Math.max(getWidth(), 620), getHeight());
    setLocationRelativeTo(getOwner());
  }

  @Override
  public void dispose() {
    if (running != null) {
      running.cancel();
    }
    super.dispose();
  }

  private static void row(JPanel form, int y, JComponent label, JComponent field) {
    GridBagConstraints gc = new GridBagConstraints();
    gc.gridy = y;
    gc.gridx = 0;
    gc.insets = new Insets(2, 2, 2, 2);
    gc.anchor = GridBagConstraints.EAST;
    form.add(label, gc);
    gc.gridx = 1;
    gc.weightx = 1;
    gc.fill = GridBagConstraints.HORIZONTAL;
    gc.anchor = GridBagConstraints.WEST;
    form.add(field, gc);
  }

  private String text(JComboBox<String> combo) {
    Object o = combo.isEditable() ? combo.getEditor().getItem() : combo.getSelectedItem();
    return o == null ? "" : o.toString().trim();
  }

  /** Domyslna nazwa pliku: schemat.html w katalogu ostatniego pliku albo domowym */
  private File defaultFile(String schemaName) {
    String last = file.getText().trim();
    File dir = last.length() > 0 ? new File(last).getAbsoluteFile().getParentFile() : null;
    if (dir == null) {
      dir = new File(System.getProperty("user.home"));
    }
    String name = schemaName.length() == 0 ? "schema" : schemaName.replaceAll("[\\\\/:*?\"<>|]", "_");
    return new File(dir, name + ".html");
  }

  private void chooseFile() {
    JFileChooser chooser = new JFileChooser();
    chooser.setFileFilter(new FileNameExtensionFilter("HTML (*.html)", "html", "htm"));
    String current = file.getText().trim();
    chooser.setSelectedFile(current.length() > 0 ? new File(current) : defaultFile(text(schema)));
    if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
      File f = chooser.getSelectedFile();
      if (!f.getName().toLowerCase().matches(".*\\.html?")) {
        f = new File(f.getPath() + ".html");
      }
      file.setText(f.getPath());
    }
  }

  /** Listy schematow i dblinkow w tle; first - takze dblinki i biezacy schemat */
  private void loadLists(final boolean first) {
    final String link = first ? "" : text(dblink);
    Thread thread = new Thread(new Runnable() {
      public void run() {
        boolean isOracle = false;
        String current = null;
        List<String> links = new ArrayList<String>();
        List<String> schemas = new ArrayList<String>();
        try {
          java.sql.Connection conn = database.getConnection();
          isOracle = SchemaLoader.isOracle(conn);
          if (first) {
            current = SchemaLoader.currentSchema(conn);
            links = SchemaLoader.dblinks(conn);
          }
          schemas = SchemaLoader.schemaNames(conn, link);
        } catch (Throwable ex) {
          // listy puste - nazwy mozna wpisac
        }
        final boolean o = isOracle;
        final String c = current;
        final List<String> l = links;
        final List<String> names = schemas;
        SwingUtilities.invokeLater(new Runnable() {
          public void run() {
            if (!isDisplayable()) {
              return;
            }
            filling = true;
            try {
              fill(first, o, c, l, names);
            } finally {
              filling = false;
            }
            status.setText(msg("sdd-choose"));
          }
        });
      }
    }, "orbada-schema-doc-lists");
    thread.setDaemon(true);
    thread.start();
  }

  private void fill(boolean first, boolean o, String current, List<String> links, List<String> names) {
    String keep = text(schema);
    if (first) {
      oracle = o;
      dblink.setVisible(o);
      dblinkLabel.setVisible(o);
      dblink.addItem("");
      for (String x : links) {
        dblink.addItem(x);
      }
      keep = current == null ? "" : current;
    }
    schema.removeAllItems();
    for (String x : names) {
      schema.addItem(x);
    }
    schema.getEditor().setItem(keep);
    schema.setSelectedItem(keep);
  }

  private void generate() {
    final String name = text(schema);
    final String link = oracle ? text(dblink) : "";
    if (name.length() == 0) {
      status.setText(msg("sdd-choose"));
      return;
    }
    if (file.getText().trim().length() == 0) {
      file.setText(defaultFile(name + (link.length() > 0 ? "@" + link : "")).getPath());
    }
    final File target = new File(file.getText().trim());
    final SchemaLoader.Options o = new SchemaLoader.Options();
    o.tables = tables.isSelected();
    o.sequences = sequences.isSelected();
    o.views = views.isSelected();
    o.code = code.isSelected();
    o.mask = mask.getText();
    o.comments = true;
    final boolean open = openAfter.isSelected();
    settings.setValue("tables", o.tables);
    settings.setValue("sequences", o.sequences);
    settings.setValue("views", o.views);
    settings.setValue("code", o.code);
    settings.setValue("open-after", open);
    settings.setValue("mask", o.mask);
    settings.setValue("file", target.getPath());
    settings.store();
    final SchemaLoader loader = new SchemaLoader();
    running = loader;
    generate.setText(msg("scd-cancel"));
    status.setText(msg("sdd-loading"));
    Thread thread = new Thread(new Runnable() {
      public void run() {
        String error = null;
        int objects = 0;
        try {
          java.sql.Connection conn = database.getConnection();
          SchemaModel.Schema s = loader.load(conn, name, link, o);
          objects = s.tables.size() + s.sequences.size() + s.code.size();
          String product = null;
          try {
            product = conn.getMetaData().getDatabaseProductName() + " " + conn.getMetaData().getDatabaseProductVersion();
          } catch (Throwable ex) {
            product = null;
          }
          String html = SchemaDoc.html(s, product, null);
          File dir = target.getAbsoluteFile().getParentFile();
          if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            throw new java.io.IOException(msg("sdd-no-dir", dir.getPath()));
          }
          Writer w = new OutputStreamWriter(new FileOutputStream(target), StandardCharsets.UTF_8);
          try {
            w.write(html);
          } finally {
            w.close();
          }
        } catch (Throwable ex) {
          error = ex.getMessage() == null ? ex.toString() : ex.getMessage();
        }
        final String text = error;
        final int count = objects;
        SwingUtilities.invokeLater(new Runnable() {
          public void run() {
            if (running == loader) {
              running = null;
            }
            if (!isDisplayable()) {
              return;
            }
            generate.setText(msg("sdd-generate"));
            if (text != null) {
              status.setText(text);
              return;
            }
            status.setText(msg("sdd-saved", count, target.getPath()));
            if (open) {
              openInBrowser(target);
            }
          }
        });
      }
    }, "orbada-schema-doc");
    thread.setDaemon(true);
    thread.start();
  }

  private void openInBrowser(File f) {
    try {
      Desktop desktop = Desktop.isDesktopSupported() ? Desktop.getDesktop() : null;
      if (desktop != null && desktop.isSupported(Desktop.Action.BROWSE)) {
        desktop.browse(f.toURI());
      } else if (desktop != null && desktop.isSupported(Desktop.Action.OPEN)) {
        desktop.open(f);
      } else {
        status.setText(msg("sdd-open-failed", "java.awt.Desktop"));
      }
    } catch (Throwable ex) {
      status.setText(msg("sdd-open-failed", ex.getMessage() == null ? ex.toString() : ex.getMessage()));
    }
  }

}

package pl.mpak.orbada.datamove.schema;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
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
import java.util.Map;
import javax.imageio.ImageIO;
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
import javax.swing.JScrollPane;
import javax.swing.JToolBar;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import pl.mpak.orbada.core.Application;
import pl.mpak.orbada.datamove.OrbadaDataMovePlugin;
import pl.mpak.orbada.plugins.ISettings;
import pl.mpak.sky.gui.swing.DarkTheme;
import pl.mpak.sky.gui.swing.SwingUtil;
import pl.mpak.sky.gui.swing.comp.TextField;
import pl.mpak.usedb.core.Database;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/**
 * ORBADA (I3): okno "Diagram ER" - schemat (w Oracle takze przez dblink), maska nazw tabel, wszystkie kolumny
 * albo tylko klucze; wczytanie w tle, diagram z ukladem automatycznym, powiekszanie, wyszukiwanie tabeli,
 * zapis do PNG i SVG.
 */
public class ErDiagramDialog extends JDialog {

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
  private String loadedName = "";

  private final JComboBox<String> schema = new JComboBox<String>();
  private final JComboBox<String> dblink = new JComboBox<String>();
  private final JLabel dblinkLabel = new JLabel(msg("scd-dblink") + ":");
  private final TextField mask = new TextField();
  private final JCheckBox allColumns = new JCheckBox(msg("erd-all-columns"), true);
  private final JButton load = new JButton(msg("erd-load"));
  private final JComboBox<String> find = new JComboBox<String>();
  private final ErDiagramPanel panel = new ErDiagramPanel();
  private final JLabel status = new JLabel(" ");

  public ErDiagramDialog(Database database) {
    super(SwingUtil.getRootFrame(), msg("erd-title"), false);
    this.database = database;
    settings = Application.get().getSettings("er-diagram-dialog");
    init();
    loadLists(true);
  }

  private void init() {
    schema.setEditable(true);
    dblink.setEditable(true);
    find.setEditable(true);
    mask.setToolTipText(msg("erd-mask-hint"));
    mask.setColumns(12);
    schema.setPreferredSize(new Dimension(180, schema.getPreferredSize().height));
    dblink.setPreferredSize(new Dimension(140, dblink.getPreferredSize().height));
    find.setPreferredSize(new Dimension(200, find.getPreferredSize().height));
    allColumns.setToolTipText(msg("erd-all-columns-hint"));

    JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
    top.add(new JLabel(msg("sdd-schema") + ":"));
    top.add(schema);
    top.add(dblinkLabel);
    top.add(dblink);
    top.add(new JLabel(msg("scd-mask") + ":"));
    top.add(mask);
    top.add(allColumns);
    top.add(load);

    JToolBar bar = new JToolBar();
    bar.setFloatable(false);
    bar.add(button("erd-zoom-in", new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        panel.setZoom(panel.getZoom() * 1.25);
        zoomStatus();
      }
    }));
    bar.add(button("erd-zoom-out", new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        panel.setZoom(panel.getZoom() / 1.25);
        zoomStatus();
      }
    }));
    bar.add(button("erd-zoom-100", new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        panel.setZoom(1.0);
        zoomStatus();
      }
    }));
    bar.add(button("erd-fit", new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        panel.fit();
        zoomStatus();
      }
    }));
    bar.addSeparator();
    bar.add(button("erd-relayout", new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        panel.relayout();
      }
    }));
    bar.addSeparator();
    bar.add(new JLabel(msg("erd-find") + ": "));
    bar.add(find);
    bar.addSeparator();
    bar.add(button("erd-save-png", new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        save(false);
      }
    }));
    bar.add(button("erd-save-svg", new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        save(true);
      }
    }));

    JPanel north = new JPanel(new BorderLayout());
    north.add(top, BorderLayout.NORTH);
    north.add(bar, BorderLayout.SOUTH);

    JScrollPane scroll = new JScrollPane(panel);
    scroll.getVerticalScrollBar().setUnitIncrement(24);
    scroll.getHorizontalScrollBar().setUnitIncrement(24);
    panel.setDark(DarkTheme.isDark());
    panel.setSelectionListener(new Runnable() {
      public void run() {
        ErDiagram.Box b = panel.getSelected();
        if (b != null) {
          status.setText(msg("erd-selected", b.name, panel.getDiagram().linksOf(b).size()));
        }
      }
    });

    status.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
    getContentPane().setLayout(new BorderLayout());
    getContentPane().add(north, BorderLayout.NORTH);
    getContentPane().add(scroll, BorderLayout.CENTER);
    getContentPane().add(status, BorderLayout.SOUTH);

    allColumns.setSelected(settings.getValue("all-columns", true));
    mask.setText(settings.getValue("mask", ""));

    dblink.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        if (!filling && "comboBoxChanged".equals(e.getActionCommand())) {
          loadLists(false);
        }
      }
    });
    load.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        if (running != null) {
          running.cancel();
          // do zakonczenia watku (przywraca "Pokaz")
          load.setEnabled(false);
        } else {
          loadDiagram();
        }
      }
    });
    find.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        if (!filling && panel.getDiagram() != null) {
          Object o = find.getEditor().getItem();
          ErDiagram.Box b = panel.getDiagram().find(o == null ? null : o.toString().trim());
          if (b != null) {
            panel.showBox(b);
          }
        }
      }
    });
    getRootPane().setDefaultButton(load);
    getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "close");
    getRootPane().getActionMap().put("close", new AbstractAction() {
      private static final long serialVersionUID = 1L;
      public void actionPerformed(ActionEvent e) {
        dispose();
      }
    });
    setSize(settings.getValue("width", 1100L).intValue(), settings.getValue("height", 760L).intValue());
    setLocationRelativeTo(getOwner());
    status.setText(msg("erd-choose"));
  }

  private JButton button(String key, ActionListener l) {
    JButton b = new JButton(msg(key));
    b.setToolTipText(msg(key + "-hint"));
    b.setFocusable(false);
    b.addActionListener(l);
    return b;
  }

  private void zoomStatus() {
    status.setText(msg("erd-zoom", Integer.valueOf((int) Math.round(panel.getZoom() * 100))));
  }

  @Override
  public void dispose() {
    if (running != null) {
      running.cancel();
    }
    settings.setValue("width", (long) getWidth());
    settings.setValue("height", (long) getHeight());
    settings.store();
    super.dispose();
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
          }
        });
      }
    }, "orbada-er-diagram-lists");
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

  private void loadDiagram() {
    final String name = text(schema);
    final String link = oracle ? text(dblink) : "";
    if (name.length() == 0) {
      status.setText(msg("erd-choose"));
      return;
    }
    final SchemaLoader.Options o = new SchemaLoader.Options();
    o.tables = true;
    o.sequences = false;
    o.views = false;
    o.code = false;
    o.mask = mask.getText();
    o.comments = true;
    final boolean all = allColumns.isSelected();
    settings.setValue("all-columns", all);
    settings.setValue("mask", o.mask);
    settings.store();
    final SchemaLoader loader = new SchemaLoader();
    running = loader;
    load.setText(msg("scd-cancel"));
    status.setText(msg("erd-loading"));
    Thread thread = new Thread(new Runnable() {
      public void run() {
        String error = null;
        ErDiagram d = null;
        try {
          SchemaModel.Schema s = loader.load(database.getConnection(), name, link, o);
          d = ErDiagram.of(s, all);
        } catch (Throwable ex) {
          error = ex.getMessage() == null ? ex.toString() : ex.getMessage();
        }
        final String text = error;
        final ErDiagram diagram = d;
        SwingUtilities.invokeLater(new Runnable() {
          public void run() {
            if (running == loader) {
              running = null;
            }
            if (!isDisplayable()) {
              return;
            }
            load.setText(msg("erd-load"));
            load.setEnabled(true);
            if (text != null) {
              status.setText(text);
              return;
            }
            loadedName = name + (link.length() > 0 ? "@" + link : "");
            panel.setDiagram(diagram);
            filling = true;
            try {
              find.removeAllItems();
              find.addItem("");
              for (ErDiagram.Box b : diagram.boxes) {
                if (!b.external) {
                  find.addItem(b.name);
                }
              }
            } finally {
              filling = false;
            }
            Map<String, Integer> st = diagram.stats();
            status.setText(st.get("tables").intValue() == 0 ? msg("erd-empty") : msg("erd-loaded", st.get("tables"), st.get("links")));
          }
        });
      }
    }, "orbada-er-diagram");
    thread.setDaemon(true);
    thread.start();
  }

  private void save(boolean svg) {
    if (panel.getDiagram() == null) {
      status.setText(msg("erd-choose"));
      return;
    }
    String ext = svg ? "svg" : "png";
    JFileChooser chooser = new JFileChooser();
    chooser.setFileFilter(new FileNameExtensionFilter(svg ? "SVG (*.svg)" : "PNG (*.png)", ext));
    String last = settings.getValue("dir", System.getProperty("user.home"));
    String base = loadedName.length() == 0 ? "diagram" : loadedName.replaceAll("[\\\\/:*?\"<>|]", "_");
    chooser.setSelectedFile(new File(last, base + "." + ext));
    if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
      return;
    }
    File f = chooser.getSelectedFile();
    if (!f.getName().toLowerCase().endsWith("." + ext)) {
      f = new File(f.getPath() + "." + ext);
    }
    try {
      if (svg) {
        Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8);
        try {
          w.write(panel.getDiagram().svg(panel.colors(), "Arial", ErDiagramPanel.FONT.getSize()));
        } finally {
          w.close();
        }
      } else {
        ImageIO.write(panel.image(), "png", f);
      }
      File dir = f.getAbsoluteFile().getParentFile();
      if (dir != null) {
        settings.setValue("dir", dir.getPath());
        settings.store();
      }
      status.setText(msg("erd-saved", f.getPath()));
    } catch (Throwable ex) {
      status.setText(ex.getMessage() == null ? ex.toString() : ex.getMessage());
    }
  }
}

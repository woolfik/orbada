package pl.mpak.orbada.export;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import pl.mpak.orbada.plugins.ISettings;
import pl.mpak.sky.gui.swing.SwingUtil;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/**
 * Opcje eksportu do JSON / Markdown (I29): miejsce docelowe (plik albo schowek) i opcja formatu.
 * Ustawienia: "to-clipboard", dla JSON "pretty", dla Markdown "null-text".
 */
public class ExportTextDialog extends JDialog {

  private static final long serialVersionUID = 1L;

  private final StringManager stringManager = StringManagerFactory.getStringManager(OrbadaExportPlugin.class);

  private final ISettings config;
  private final boolean markdown;
  private boolean ok;

  private JRadioButton radioFile;
  private JRadioButton radioClipboard;
  private JCheckBox checkPretty;
  private JTextField textNull;

  private ExportTextDialog(ISettings config, boolean markdown) {
    super(SwingUtil.getRootFrame(), true);
    this.config = config;
    this.markdown = markdown;
    setTitle(stringManager.getString(markdown ? "ExportTextDialog-markdown-title" : "ExportTextDialog-json-title"));
    setDefaultCloseOperation(DISPOSE_ON_CLOSE);
    build();
    load();
    pack();
    SwingUtil.centerWithinScreen(this);
  }

  /** Pokazuje okno; true po OK (ustawienia zapisane w config). */
  public static boolean showDialog(ISettings config, boolean markdown) {
    ExportTextDialog dialog = new ExportTextDialog(config, markdown);
    dialog.setVisible(true);
    return dialog.ok;
  }

  private void build() {
    JPanel main = new JPanel(new GridBagLayout());
    main.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
    GridBagConstraints g = new GridBagConstraints();
    g.gridx = 0;
    g.gridy = 0;
    g.anchor = GridBagConstraints.WEST;
    g.fill = GridBagConstraints.HORIZONTAL;
    g.insets = new Insets(2, 2, 2, 2);

    JPanel target = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    target.setBorder(BorderFactory.createTitledBorder(stringManager.getString("ExportTextDialog-target")));
    radioFile = new JRadioButton(stringManager.getString("ExportTextDialog-to-file"));
    radioClipboard = new JRadioButton(stringManager.getString("ExportTextDialog-to-clipboard"));
    ButtonGroup group = new ButtonGroup();
    group.add(radioFile);
    group.add(radioClipboard);
    target.add(radioFile);
    target.add(radioClipboard);
    g.gridwidth = 2;
    main.add(target, g);

    g.gridy++;
    if (markdown) {
      g.gridwidth = 1;
      g.weightx = 0;
      main.add(new JLabel(stringManager.getString("ExportTextDialog-null-text")), g);
      textNull = new JTextField(12);
      g.gridx = 1;
      g.weightx = 1;
      main.add(textNull, g);
    }
    else {
      checkPretty = new JCheckBox(stringManager.getString("ExportTextDialog-pretty"));
      main.add(checkPretty, g);
    }

    JButton buttonOk = new JButton(new AbstractAction(stringManager.getString("ExportTextDialog-ok")) {
      private static final long serialVersionUID = 1L;
      public void actionPerformed(ActionEvent e) {
        save();
        ok = true;
        dispose();
      }
    });
    AbstractAction cancel = new AbstractAction(stringManager.getString("ExportTextDialog-cancel")) {
      private static final long serialVersionUID = 1L;
      public void actionPerformed(ActionEvent e) {
        dispose();
      }
    };
    JButton buttonCancel = new JButton(cancel);
    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
    buttons.add(buttonOk);
    buttons.add(buttonCancel);
    SwingUtil.setButtonSizesTheSame(new JButton[] {buttonOk, buttonCancel});

    getContentPane().setLayout(new BorderLayout());
    getContentPane().add(main, BorderLayout.CENTER);
    getContentPane().add(buttons, BorderLayout.SOUTH);
    getRootPane().setDefaultButton(buttonOk);
    getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "cancel");
    getRootPane().getActionMap().put("cancel", cancel);
  }

  private void load() {
    boolean clipboard = config.getValue("to-clipboard", false);
    radioClipboard.setSelected(clipboard);
    radioFile.setSelected(!clipboard);
    if (markdown) {
      textNull.setText(config.getValue("null-text", ""));
    }
    else {
      checkPretty.setSelected(config.getValue("pretty", false));
    }
  }

  private void save() {
    config.setValue("to-clipboard", radioClipboard.isSelected());
    if (markdown) {
      config.setValue("null-text", textNull.getText());
    }
    else {
      config.setValue("pretty", checkPretty.isSelected());
    }
    config.store();
  }

}

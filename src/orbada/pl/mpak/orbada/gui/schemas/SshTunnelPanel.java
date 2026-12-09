package pl.mpak.orbada.gui.schemas;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.io.File;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JRadioButton;
import javax.swing.JTextField;
import javax.swing.UIManager;
import pl.mpak.orbada.Consts;
import pl.mpak.orbada.util.SshTunnel;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/**
 * I26: zakladka "SSH" okna polaczenia - tunel SSH do serwera bazy (dla kazdego sterownika z serwerem w URL).
 * Ustawienia zapisywane jako orbada.ssh.* we wlasnosciach uzytkownika polaczenia (SshTunnel.Config).
 */
public class SshTunnelPanel extends JPanel {

  private static final long serialVersionUID = 1L;

  private final static StringManager stringManager = StringManagerFactory.getStringManager(Consts.class);

  private final JCheckBox checkEnabled = new JCheckBox(stringManager.getString("SshTunnelPanel-enabled"));
  private final JTextField textHost = new JTextField(20);
  private final JTextField textPort = new JTextField(String.valueOf(SshTunnel.defaultPort), 6);
  private final JTextField textUser = new JTextField(20);
  private final JRadioButton radioPassword = new JRadioButton(stringManager.getString("SshTunnelPanel-auth-password"));
  private final JRadioButton radioKey = new JRadioButton(stringManager.getString("SshTunnelPanel-auth-key"));
  private final JPasswordField textPassword = new JPasswordField(20);
  private final JTextField textKey = new JTextField(20);
  private final JButton buttonKey = new JButton("...");
  private final JPasswordField textPassphrase = new JPasswordField(20);
  private final JTextField textTarget = new JTextField(20);
  private final JButton buttonTest = new JButton(stringManager.getString("SshTunnelPanel-test"));
  private final JLabel[] hints = new JLabel[3];
  private final JPanel fields = new JPanel(new GridBagLayout());
  private final JPanel auth;
  private final JPanel key;

  public SshTunnelPanel() {
    super(new BorderLayout());
    setOpaque(false);
    setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
    fields.setOpaque(false);
    ButtonGroup bg = new ButtonGroup();
    bg.add(radioPassword);
    bg.add(radioKey);
    radioPassword.setSelected(true);
    for (JComponent c : new JComponent[] {checkEnabled, radioPassword, radioKey}) {
      c.setOpaque(false);
    }

    auth = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
    auth.setOpaque(false);
    auth.add(radioPassword);
    auth.add(javax.swing.Box.createHorizontalStrut(12));
    auth.add(radioKey);
    key = new JPanel(new BorderLayout(4, 0));
    key.setOpaque(false);
    key.add(textKey, BorderLayout.CENTER);
    key.add(buttonKey, BorderLayout.EAST);
    JPanel test = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
    test.setOpaque(false);
    test.add(buttonTest);

    int y = 0;
    GridBagConstraints c = new GridBagConstraints();
    c.gridx = 0;
    c.gridy = y++;
    c.gridwidth = 2;
    c.anchor = GridBagConstraints.LINE_START;
    c.insets = new Insets(0, 0, 6, 0);
    fields.add(checkEnabled, c);
    addRow(y++, "SshTunnelPanel-host", textHost, true);
    addRow(y++, "SshTunnelPanel-port", textPort, false);
    addRow(y++, "SshTunnelPanel-user", textUser, true);
    addRow(y++, "SshTunnelPanel-auth", auth, true);
    addRow(y++, "SshTunnelPanel-password", textPassword, true);
    addRow(y++, "SshTunnelPanel-key", key, true);
    addRow(y++, null, hints[0] = hint("SshTunnelPanel-key-hint"), true);
    addRow(y++, "SshTunnelPanel-passphrase", textPassphrase, true);
    addRow(y++, null, hints[1] = hint("SshTunnelPanel-passphrase-hint"), true);
    addRow(y++, "SshTunnelPanel-target", textTarget, true);
    addRow(y++, null, hints[2] = hint("SshTunnelPanel-target-hint"), true);
    addRow(y++, null, test, true);
    add(fields, BorderLayout.NORTH);

    ActionListener al = new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        updateEnabled();
      }
    };
    checkEnabled.addActionListener(al);
    radioPassword.addActionListener(al);
    radioKey.addActionListener(al);
    buttonKey.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        chooseKey();
      }
    });
    updateEnabled();
  }

  /** Przycisk "Sprawdz SSH" - obsluge (polaczenie w tle) podpina SchemaEditDialog */
  public JButton getTestButton() {
    return buttonTest;
  }

  public SshTunnel.Config getConfig() {
    SshTunnel.Config c = new SshTunnel.Config();
    c.enabled = checkEnabled.isSelected();
    c.host = textHost.getText().trim();
    try {
      c.port = Integer.parseInt(textPort.getText().trim());
    } catch (NumberFormatException ex) {
      c.port = textPort.getText().trim().isEmpty() ? SshTunnel.defaultPort : -1;
    }
    c.user = textUser.getText().trim();
    c.useKey = radioKey.isSelected();
    c.password = new String(textPassword.getPassword());
    c.keyFile = textKey.getText().trim();
    c.passphrase = new String(textPassphrase.getPassword());
    c.targetHost = textTarget.getText().trim();
    return c;
  }

  public void setConfig(SshTunnel.Config c) {
    checkEnabled.setSelected(c.enabled);
    textHost.setText(c.host);
    textPort.setText(String.valueOf(c.port));
    textUser.setText(c.user);
    radioKey.setSelected(c.useKey);
    radioPassword.setSelected(!c.useKey);
    textPassword.setText(c.password);
    textKey.setText(c.keyFile);
    textPassphrase.setText(c.passphrase);
    textTarget.setText(c.targetHost);
    updateEnabled();
  }

  private void updateEnabled() {
    boolean on = checkEnabled.isSelected();
    boolean key = radioKey.isSelected();
    for (Object o : new Object[] {textHost, textPort, textUser, auth, radioPassword, radioKey, textTarget, buttonTest}) {
      ((JComponent)o).setEnabled(on);
    }
    textPassword.setEnabled(on && !key);
    textKey.setEnabled(on && key);
    buttonKey.setEnabled(on && key);
    this.key.setEnabled(on && key);
    textPassphrase.setEnabled(on && key);
    hints[0].setEnabled(on && key);
    hints[1].setEnabled(on && key);
    hints[2].setEnabled(on);
    // etykiety wierszy jak pola obok
    for (java.awt.Component comp : fields.getComponents()) {
      if (comp instanceof JLabel && ((JLabel)comp).getLabelFor() != null) {
        comp.setEnabled(((JLabel)comp).getLabelFor().isEnabled());
      }
    }
  }

  private void chooseKey() {
    File dir = textKey.getText().trim().isEmpty() ? new File(System.getProperty("user.home"), ".ssh") : new File(textKey.getText().trim()).getParentFile();
    JFileChooser fc = new JFileChooser(dir != null && dir.isDirectory() ? dir : new File(System.getProperty("user.home")));
    fc.setDialogTitle(stringManager.getString("SshTunnelPanel-key-select"));
    fc.setFileHidingEnabled(false);
    if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
      textKey.setText(fc.getSelectedFile().getAbsolutePath());
    }
  }

  private static JLabel hint(String key) {
    JLabel l = new JLabel(stringManager.getString(key));
    Color hint = UIManager.getColor("Label.disabledForeground");
    l.setForeground(hint == null ? Color.GRAY : hint);
    return l;
  }

  private void addRow(int y, String labelKey, JComponent field, boolean fill) {
    GridBagConstraints c = new GridBagConstraints();
    c.gridy = y;
    c.gridx = 0;
    c.anchor = GridBagConstraints.LINE_END;
    c.insets = new Insets(2, 0, 2, 6);
    JLabel l = new JLabel(labelKey == null ? "" : stringManager.getString(labelKey));
    l.setHorizontalAlignment(JLabel.RIGHT);
    l.setPreferredSize(new java.awt.Dimension(SchemaEditDialog.labelWidth, l.getPreferredSize().height));
    l.setMinimumSize(l.getPreferredSize());
    if (labelKey != null) {
      l.setLabelFor(field);
    }
    SchemaEditDialog.fixWidth(field);
    fields.add(l, c);
    c = new GridBagConstraints();
    c.gridy = y;
    c.gridx = 1;
    c.weightx = 1;
    c.anchor = GridBagConstraints.LINE_START;
    c.fill = fill ? GridBagConstraints.HORIZONTAL : GridBagConstraints.NONE;
    c.insets = new Insets(2, 0, 2, 0);
    fields.add(field, c);
  }
}

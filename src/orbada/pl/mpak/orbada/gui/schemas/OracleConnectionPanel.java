package pl.mpak.orbada.gui.schemas;

import java.awt.CardLayout;
import java.awt.Color;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.io.File;
import java.util.List;
import java.util.Properties;
import javax.swing.ButtonGroup;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import pl.mpak.orbada.Consts;
import pl.mpak.orbada.core.Application;
import pl.mpak.orbada.util.OracleConnect;
import pl.mpak.orbada.util.OracleConnect.Kind;
import pl.mpak.orbada.util.OracleConnect.Spec;
import pl.mpak.orbada.util.TnsNames;
import pl.mpak.sky.gui.mr.ModalResult;
import pl.mpak.sky.gui.swing.MessageBox;
import pl.mpak.util.ExceptionUtil;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/**
 * ORBADA (F15): czesc okna polaczenia dla Oracle - jak w SQL Developerze. Rola i rodzaj polaczenia
 * (podstawowe: host/port/usluga albo SID, alias TNS, wallet / Cloud, wlasny URL); sterownik i jego wlasnosci
 * dobiera Orbada (OracleConnect). Uzytkownik i haslo sa wspolne z reszta okna (SchemaEditDialog).
 */
public class OracleConnectionPanel extends JPanel {

  private static final long serialVersionUID = 1L;

  private final static StringManager stringManager = StringManagerFactory.getStringManager(Consts.class);

  private final static String cardBasic = "basic";
  private final static String cardTns = "tns";
  private final static String cardCloud = "cloud";
  private final static String cardUrl = "url";

  private final JComboBox<String> comboRole = new JComboBox<String>();
  private final JComboBox<String> comboKind = new JComboBox<String>();
  private final JPanel cards = new JPanel(new CardLayout());
  // podstawowe
  private final JTextField textHost = new JTextField();
  private final JTextField textPort = new JTextField("1521", 6);
  private final JRadioButton radioService = new JRadioButton(stringManager.getString("OracleConnectionPanel-service"));
  private final JRadioButton radioSid = new JRadioButton(stringManager.getString("OracleConnectionPanel-sid"));
  private final JTextField textService = new JTextField();
  // TNS
  private final JComboBox<String> comboAlias = new JComboBox<String>();
  private final JLabel labelTnsDir = new JLabel(" ");
  private String tnsDir = "";
  // wallet / Cloud
  private final JTextField textWallet = new JTextField();
  private final JComboBox<String> comboCloudService = new JComboBox<String>();
  // wlasny URL
  private final JTextField textUrl = new JTextField();
  private final JLabel labelUrl = new JLabel(" ");

  private boolean loading;

  public OracleConnectionPanel() {
    super(new GridBagLayout());
    setOpaque(false);
    for (String r : OracleConnect.roles) {
      comboRole.addItem(r.length() == 0 ? stringManager.getString("OracleConnectionPanel-role-default") : r);
    }
    for (String k : new String[] {"basic", "tns", "cloud", "url"}) {
      comboKind.addItem(stringManager.getString("OracleConnectionPanel-kind-" + k));
    }
    for (JTextField f : new JTextField[] {textHost, textService, textWallet, textUrl}) {
      f.setColumns(20);
    }
    comboAlias.setEditable(true);
    comboCloudService.setEditable(true);
    ButtonGroup bg = new ButtonGroup();
    bg.add(radioService);
    bg.add(radioSid);
    radioService.setSelected(true);
    radioService.setOpaque(false);
    radioSid.setOpaque(false);
    cards.setOpaque(false);
    cards.add(createBasic(), cardBasic);
    cards.add(createTns(), cardTns);
    cards.add(createCloud(), cardCloud);
    cards.add(createUrl(), cardUrl);

    int y = 0;
    addRow(this, y++, "OracleConnectionPanel-role", comboRole, false);
    addRow(this, y++, "OracleConnectionPanel-kind", comboKind, false);
    GridBagConstraints c = new GridBagConstraints();
    c.gridx = 0;
    c.gridy = y++;
    c.gridwidth = 2;
    c.fill = GridBagConstraints.HORIZONTAL;
    // bez weightx: element na dwie kolumny oddawalby zapas szerokosci takze kolumnie etykiet
    c.insets = new Insets(4, 0, 0, 0);
    add(cards, c);
    Color hint = UIManager.getColor("Label.disabledForeground");
    labelUrl.setForeground(hint == null ? Color.GRAY : hint);
    labelTnsDir.setForeground(labelUrl.getForeground());
    addRow(this, y++, "OracleConnectionPanel-url", labelUrl, true);

    comboKind.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        showCard();
        changed();
      }
    });
    ActionListener al = new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        changed();
      }
    };
    comboRole.addActionListener(al);
    comboAlias.addActionListener(al);
    comboCloudService.addActionListener(al);
    radioService.addActionListener(al);
    radioSid.addActionListener(al);
    DocumentListener dl = new DocumentListener() {
      public void insertUpdate(DocumentEvent e) { changed(); }
      public void removeUpdate(DocumentEvent e) { changed(); }
      public void changedUpdate(DocumentEvent e) { changed(); }
    };
    for (JTextField f : new JTextField[] {textHost, textPort, textService, textUrl}) {
      f.getDocument().addDocumentListener(dl);
    }
    ((JTextField)comboAlias.getEditor().getEditorComponent()).getDocument().addDocumentListener(dl);
    ((JTextField)comboCloudService.getEditor().getEditorComponent()).getDocument().addDocumentListener(dl);
    showCard();
    changed();
  }

  private JPanel createBasic() {
    JPanel p = card();
    addRow(p, 0, "OracleConnectionPanel-host", textHost, true);
    JPanel port = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
    port.setOpaque(false);
    port.add(textPort);
    addRow(p, 1, "OracleConnectionPanel-port", port, true);
    JPanel radios = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
    radios.setOpaque(false);
    radios.add(radioService);
    radios.add(radioSid);
    addRow(p, 2, null, radios, true);
    addRow(p, 3, "OracleConnectionPanel-database", textService, true);
    return top(p, 4);
  }

  private JPanel createTns() {
    JPanel p = card();
    JButton choose = new JButton(stringManager.getString("OracleConnectionPanel-tns-choose"));
    choose.setToolTipText(stringManager.getString("OracleConnectionPanel-tns-choose-hint"));
    choose.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        chooseTnsAlias();
      }
    });
    addRow(p, 0, "OracleConnectionPanel-alias", withButton(comboAlias, choose), true);
    addRow(p, 1, "OracleConnectionPanel-tns-dir", labelTnsDir, true);
    return top(p, 2);
  }

  private JPanel createCloud() {
    JPanel p = card();
    JButton browse = new JButton("...");
    browse.setToolTipText(stringManager.getString("OracleConnectionPanel-wallet-hint"));
    browse.addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        chooseWallet();
      }
    });
    textWallet.setEditable(false);
    addRow(p, 0, "OracleConnectionPanel-wallet", withButton(textWallet, browse), true);
    addRow(p, 1, "OracleConnectionPanel-cloud-service", comboCloudService, true);
    JLabel info = new JLabel(stringManager.getString("OracleConnectionPanel-wallet-info"));
    info.setForeground(labelUrl.getForeground());
    addRow(p, 2, null, info, true);
    return top(p, 3);
  }

  private JPanel createUrl() {
    JPanel p = card();
    addRow(p, 0, "OracleConnectionPanel-custom-url", textUrl, true);
    JLabel info = new JLabel(stringManager.getString("OracleConnectionPanel-custom-url-info"));
    info.setForeground(labelUrl.getForeground());
    addRow(p, 1, null, info, true);
    return top(p, 2);
  }

  /** Wiersze karty przy gornej krawedzi - CardLayout daje kazdej karcie wysokosc najwyzszej */
  private static JPanel top(JPanel p, int y) {
    GridBagConstraints c = new GridBagConstraints();
    c.gridy = y;
    c.weighty = 1;
    p.add(javax.swing.Box.createVerticalGlue(), c);
    return p;
  }

  private static JPanel card() {
    JPanel p = new JPanel(new GridBagLayout());
    p.setOpaque(false);
    return p;
  }

  private static JPanel withButton(JComponent field, JButton button) {
    JPanel p = new JPanel(new java.awt.BorderLayout(4, 0));
    p.setOpaque(false);
    button.setMargin(new Insets(0, 6, 0, 6));
    p.add(field, java.awt.BorderLayout.CENTER);
    p.add(button, java.awt.BorderLayout.EAST);
    return p;
  }

  /** Wiersz etykieta + pole; szerokosc etykiet jak w reszcie okna (SchemaEditDialog.labelWidth) */
  private static void addRow(JPanel p, int y, String labelKey, JComponent field, boolean fill) {
    GridBagConstraints c = new GridBagConstraints();
    c.gridy = y;
    c.gridx = 0;
    c.anchor = GridBagConstraints.LINE_END;
    c.insets = new Insets(2, 0, 2, 6);
    JLabel l = new JLabel(labelKey == null ? "" : stringManager.getString(labelKey));
    l.setHorizontalAlignment(JLabel.RIGHT);
    l.setPreferredSize(new java.awt.Dimension(SchemaEditDialog.labelWidth, l.getPreferredSize().height));
    l.setMinimumSize(l.getPreferredSize());
    l.setLabelFor(field);
    SchemaEditDialog.fixWidth(field);
    p.add(l, c);
    c = new GridBagConstraints();
    c.gridy = y;
    c.gridx = 1;
    c.weightx = 1;
    c.anchor = GridBagConstraints.LINE_START;
    c.fill = fill ? GridBagConstraints.HORIZONTAL : GridBagConstraints.NONE;
    c.insets = new Insets(2, 0, 2, 0);
    p.add(field, c);
  }

  private Kind kind() {
    switch (comboKind.getSelectedIndex()) {
      case 1:
        return Kind.TNS;
      case 2:
        return Kind.CLOUD;
      case 3:
        return Kind.URL;
      default:
        return radioSid.isSelected() ? Kind.SID : Kind.SERVICE;
    }
  }

  private void showCard() {
    String[] names = {cardBasic, cardTns, cardCloud, cardUrl};
    int i = Math.max(0, comboKind.getSelectedIndex());
    ((CardLayout)cards.getLayout()).show(cards, names[i]);
    if (i == 1 && comboAlias.getItemCount() == 0) {
      loadTnsAliases(tnsDir);
    }
  }

  private void changed() {
    if (loading) {
      return;
    }
    String url = OracleConnect.buildUrl(getSpec());
    labelUrl.setText(url.length() == 0 ? " " : url);
    labelUrl.setToolTipText(url.length() == 0 ? null : url);
  }

  /** Stan pol okna */
  public Spec getSpec() {
    Spec s = new Spec();
    s.kind = kind();
    s.role = OracleConnect.roles[Math.max(0, comboRole.getSelectedIndex())];
    switch (s.kind) {
      case SERVICE:
      case SID:
        s.host = textHost.getText().trim();
        s.port = textPort.getText().trim();
        s.database = textService.getText().trim();
        break;
      case TNS:
        s.database = editorText(comboAlias);
        s.directory = tnsDir;
        break;
      case CLOUD:
        s.database = editorText(comboCloudService);
        s.directory = textWallet.getText().trim();
        break;
      default:
        s.url = textUrl.getText().trim();
        break;
    }
    return s;
  }

  /** Ustawia pola okna ze stanu (np. rozpoznanego z zapisanego polaczenia) */
  public void setSpec(Spec s) {
    loading = true;
    try {
      comboRole.setSelectedIndex(Math.max(0, java.util.Arrays.asList(OracleConnect.roles).indexOf(OracleConnect.normalizeRole(s.role))));
      switch (s.kind) {
        case SERVICE:
        case SID:
          comboKind.setSelectedIndex(0);
          textHost.setText(s.host);
          textPort.setText(s.port.length() == 0 ? "1521" : s.port);
          textService.setText(s.database);
          (s.kind == Kind.SID ? radioSid : radioService).setSelected(true);
          break;
        case TNS:
          comboKind.setSelectedIndex(1);
          tnsDir = s.directory;
          loadTnsAliases(tnsDir);
          comboAlias.setSelectedItem(s.database);
          break;
        case CLOUD:
          comboKind.setSelectedIndex(2);
          textWallet.setText(s.directory);
          loadCloudServices(s.directory);
          comboCloudService.setSelectedItem(s.database);
          break;
        default:
          comboKind.setSelectedIndex(3);
          textUrl.setText(s.url);
          break;
      }
      showCard();
    } finally {
      loading = false;
    }
    changed();
  }

  /** Host do zapisania w polaczeniu (nazwa {user}@{host}, lista polaczen); dla aliasu - z tnsnames.ora */
  public String resolvedHost() {
    Spec s = getSpec();
    switch (s.kind) {
      case SERVICE:
      case SID:
        return s.host;
      case TNS:
      case CLOUD:
        return OracleConnect.hostOf(descriptor(s));
      default:
        return OracleConnect.hostOf(s.url);
    }
  }

  /** Port do zapisania w polaczeniu; pusty - nieznany */
  public String resolvedPort() {
    Spec s = getSpec();
    switch (s.kind) {
      case SERVICE:
      case SID:
        return s.port.length() == 0 ? "1521" : s.port;
      case TNS:
      case CLOUD:
        return OracleConnect.portOf(descriptor(s));
      default:
        return OracleConnect.portOf(s.url);
    }
  }

  private String descriptor(Spec s) {
    File dir = s.directory.length() == 0 ? TnsNames.findTnsAdmin(new Properties()) : new File(s.directory);
    if (dir == null || !new File(dir, TnsNames.fileName).isFile() || s.database.length() == 0) {
      return null;
    }
    try {
      for (java.util.Map.Entry<String, String> e : TnsNames.parse(new File(dir, TnsNames.fileName)).entrySet()) {
        if (e.getKey().equalsIgnoreCase(s.database)) {
          return e.getValue();
        }
      }
    } catch (Exception ex) {
      // nieczytelny tnsnames.ora - bez hosta
    }
    return null;
  }

  /** Komunikat o brakujacym polu albo null, gdy polaczenie jest kompletne */
  public String validateSpec() {
    Spec s = getSpec();
    switch (s.kind) {
      case SERVICE:
      case SID:
        if (s.host.length() == 0) {
          return stringManager.getString("OracleConnectionPanel-need-host");
        }
        if (s.port.length() > 0 && !s.port.matches("\\d{1,5}")) {
          return stringManager.getString("OracleConnectionPanel-need-port");
        }
        if (s.database.length() == 0) {
          return stringManager.getString("OracleConnectionPanel-need-database");
        }
        return null;
      case TNS:
        return s.database.length() == 0 ? stringManager.getString("OracleConnectionPanel-need-alias") : null;
      case CLOUD:
        if (!OracleConnect.isWalletDir(new File(s.directory))) {
          return stringManager.getString("OracleConnectionPanel-need-wallet");
        }
        return s.database.length() == 0 ? stringManager.getString("OracleConnectionPanel-need-alias") : null;
      default:
        return s.url.regionMatches(true, 0, "jdbc:oracle:", 0, 12) ? null : stringManager.getString("OracleConnectionPanel-need-url");
    }
  }

  private void loadTnsAliases(String dir) {
    File d = dir == null || dir.length() == 0 ? TnsNames.findTnsAdmin(new Properties()) : new File(dir);
    labelTnsDir.setText(d == null ? stringManager.getString("OracleConnectionPanel-tns-none") : d.getAbsolutePath()
      + (dir == null || dir.length() == 0 ? " " + stringManager.getString("OracleConnectionPanel-tns-auto") : ""));
    fill(comboAlias, OracleConnect.aliases(d));
  }

  private void loadCloudServices(String dir) {
    fill(comboCloudService, OracleConnect.aliases(dir == null || dir.length() == 0 ? null : new File(dir)));
  }

  private void fill(JComboBox<String> combo, List<String> items) {
    String current = editorText(combo);
    boolean was = loading;
    loading = true;
    try {
      combo.setModel(new DefaultComboBoxModel<String>(items.toArray(new String[items.size()])));
      combo.setSelectedItem(current);
    } finally {
      loading = was;
    }
  }

  private static String editorText(JComboBox<String> combo) {
    Object o = combo.isEditable() ? combo.getEditor().getItem() : combo.getSelectedItem();
    return o == null ? "" : o.toString().trim();
  }

  private void chooseTnsAlias() {
    Properties props = new Properties();
    if (tnsDir.length() > 0) {
      props.setProperty(TnsNames.tnsAdminProperty, tnsDir);
    }
    TnsAliasDialog.Result r = TnsAliasDialog.show(SwingUtilities.getWindowAncestor(this), props, editorText(comboAlias));
    if (r == null) {
      return;
    }
    if (r.tnsAdmin != null) {
      tnsDir = r.tnsAdmin.getAbsolutePath();
    }
    loadTnsAliases(tnsDir);
    comboAlias.setSelectedItem(r.alias);
    changed();
  }

  private void chooseWallet() {
    String current = textWallet.getText().trim();
    JFileChooser chooser = new JFileChooser(current.length() == 0 ? null : new File(current));
    chooser.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
    chooser.setFileFilter(new FileNameExtensionFilter(stringManager.getString("OracleConnectionPanel-wallet-filter"), "zip"));
    chooser.setDialogTitle(stringManager.getString("OracleConnectionPanel-wallet-select"));
    Window owner = SwingUtilities.getWindowAncestor(this);
    if (chooser.showOpenDialog(owner) != JFileChooser.APPROVE_OPTION) {
      return;
    }
    File f = chooser.getSelectedFile();
    try {
      if (f.isFile()) {
        // zip z Autonomous Database: rozpakowany do profilu Orbady (~/.orbada/wallets/<nazwa>)
        f = OracleConnect.unpackWallet(f, new File(Application.get().getConfigPath(), "wallets"));
      } else if (!OracleConnect.isWalletDir(f)) {
        MessageBox.show(owner, stringManager.getString("OracleConnectionPanel-wallet"),
          String.format(stringManager.getString("SchemaEditDialog-wallet-no-sso"), f.getAbsolutePath()), ModalResult.OK, MessageBox.ERROR);
        return;
      }
    } catch (Exception ex) {
      ExceptionUtil.processException(ex);
      MessageBox.show(owner, stringManager.getString("OracleConnectionPanel-wallet"), ex.getMessage(), ModalResult.OK, MessageBox.ERROR);
      return;
    }
    textWallet.setText(f.getAbsolutePath());
    loadCloudServices(f.getAbsolutePath());
    if (editorText(comboCloudService).length() == 0 && comboCloudService.getItemCount() > 0) {
      comboCloudService.setSelectedIndex(0);
    }
    changed();
  }

}

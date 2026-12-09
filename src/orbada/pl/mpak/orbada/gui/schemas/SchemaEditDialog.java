package pl.mpak.orbada.gui.schemas;

import java.awt.Component;
import java.awt.event.ItemEvent;
import java.awt.event.ItemListener;
import java.beans.IntrospectionException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.sql.DriverPropertyInfo;
import java.util.ArrayList;
import java.util.Properties;
import pl.mpak.orbada.util.OracleConnect;
import pl.mpak.orbada.util.SshTunnel;
import pl.mpak.orbada.util.TnsNames;
import javax.swing.AbstractButton;
import javax.swing.ImageIcon;
import javax.swing.JComponent;
import pl.mpak.orbada.Consts;
import pl.mpak.orbada.core.Application;
import pl.mpak.orbada.db.ConnectionFactory;
import pl.mpak.orbada.db.SwingSshPrompter;
import pl.mpak.orbada.db.Driver;
import pl.mpak.orbada.db.DriverClassLoaderManager;
import pl.mpak.orbada.db.InternalDatabase;
import pl.mpak.orbada.db.Schema;
import pl.mpak.orbada.plugins.ISettingsComponent;
import pl.mpak.orbada.plugins.providers.SchemaSettingsProvider;
import pl.mpak.sky.gui.mr.ModalResult;
import pl.mpak.sky.gui.swing.MessageBox;
import pl.mpak.sky.gui.swing.SwingUtil;
import pl.mpak.usedb.UseDBException;
import pl.mpak.usedb.core.Database;
import pl.mpak.usedb.core.Query;
import pl.mpak.usedb.gui.FieldLinkType;
import pl.mpak.usedb.gui.RecordLink;
import pl.mpak.usedb.gui.linkreq.FieldRequeiredNotNull;
import pl.mpak.usedb.gui.swing.QueryComboBoxModel;
import pl.mpak.usedb.gui.swing.QueryListCellRenderer;
import pl.mpak.util.ExceptionUtil;
import pl.mpak.util.FileUtil;
import pl.mpak.util.StreamUtil;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;
import pl.mpak.util.files.FileExtensionFilter;
import pl.mpak.util.id.UniqueID;
import pl.mpak.util.task.Task;
import pl.mpak.util.task.TaskPool;
import pl.mpak.util.variant.Variant;
import pl.mpak.util.variant.VariantType;
import pl.mpak.waitdlg.WaitDialog;

/**
 *
 * @author  akaluza
 */
public class SchemaEditDialog extends javax.swing.JDialog {
  
  private final static StringManager stringManager = StringManagerFactory.getStringManager(Consts.class);

  private String sch_id;
  private int modalResult = ModalResult.NONE;
  private Schema schema;
  private RecordLink schemaLink;
  private Query queryDrivers;
  private ArrayList<SchemaSetting> settinsList = new ArrayList<SchemaSetting>();
  private javax.swing.JButton buttonTns;
  private javax.swing.JButton buttonWallet;
  private javax.swing.JPanel panelOracleButtons;
  // F15: polaczenie Oracle bez wyboru sterownika (OracleConnectionPanel zamiast pol host/baza/URL)
  private javax.swing.JPanel panelDatabase;
  private javax.swing.JPanel panelDriverCards;
  private OracleConnectionPanel oraclePanel;
  /** I26: zakladka SSH */
  private SshTunnelPanel sshPanel;
  private boolean oracleMode;
  private boolean initializing = true;
  private String lastSyncedProperties;
  /** Szerokosc kolumny etykiet zakladki Ogolne (takze OracleConnectionPanel) */
  final static int labelWidth = 160;
  
  public SchemaEditDialog(String sch_id) throws IntrospectionException, UseDBException {
    super(SwingUtil.getRootFrame());
    this.sch_id = sch_id;
    initComponents();
    init();
  }
  
  public SchemaEditDialog(Schema schema) throws IntrospectionException, UseDBException {
    super(SwingUtil.getRootFrame());
    this.schema = schema;
    initComponents();
    init();
  }

  public static String showDialog(String sch_id) throws IntrospectionException, UseDBException {
    SchemaEditDialog dialog = new SchemaEditDialog(sch_id);
    dialog.setVisible(true);
    if (dialog.getModalResult() == ModalResult.OK) {
      return dialog.sch_id;
    }
    return null;
  }
  
  public static String showDialog(Schema schema) throws IntrospectionException, UseDBException {
    SchemaEditDialog dialog = new SchemaEditDialog(schema);
    dialog.setVisible(true);
    if (dialog.getModalResult() == ModalResult.OK) {
      return dialog.sch_id;
    }
    return null;
  }

  private void init() throws IntrospectionException, UseDBException {
    initTnsButton();
    schemaLink = new RecordLink();
    schemaLink.add("SCH_NAME", textSchName, new FieldRequeiredNotNull(stringManager.getString("SchemaEditDialog-schema-name")));
    schemaLink.add("SCH_DRV_ID", comboSchDrvId, "selectedItem");
    schemaLink.add("SCH_HOST", textSchHost);
    schemaLink.add("SCH_USER", textSchUser);
    schemaLink.add("SCH_PASSWORD", textSchPassword);
    schemaLink.add("SCH_DATABASE", textSchDatabase);
    schemaLink.add("SCH_PORT", textSchPort, "text", VariantType.varInteger);
    schemaLink.add("SCH_URL", textSchUrl);
    schemaLink.add("SCH_AUTO_COMMIT", checkSchAutoCommit, "selected", FieldLinkType.Boolean_TN);
    schemaLink.add("SCH_PROPERTIES", textProperties);
    schemaLink.add("SCH_USER_PROPERTIES", textUserProperties);

    boolean newSchema = false;
    if (sch_id != null) {
      schema = new Schema(InternalDatabase.get(), sch_id);
    }
    else if (schema != null) {
      schema.fieldByName("sch_id").setString(new UniqueID().toString());
      schema.fieldByName("sch_selected").setValue(null);
      if (!Application.get().isUserAdmin() || schema.getUsrId() != null) {
        schema.setUsrId(Application.get().getUserId());
      }
    }
    else {
      schema = new Schema(InternalDatabase.get());
      schema.setUsrId(Application.get().getUserId());
      schema.fieldByName("SCH_NAME").setString("{user}@{host}");
      newSchema = true;
    }
    String currentDrvId = schema.fieldByName("SCH_DRV_ID").getValue().isNullValue() ? "" : schema.fieldByName("SCH_DRV_ID").getValue().toString();

    queryDrivers = InternalDatabase.get().createQuery();
    try {
      queryDrivers.setCacheData(true);
      // F15: stare sterowniki Oracle (ojdbc14, OCI, ojdbc11, TNS) tylko dla polaczen, ktore juz ich uzywaja -
      // nowe polaczenia Oracle ida przez wpis "Oracle" bez wyboru sterownika (o ile jest w bazie Orbady)
      // stare sterowniki Oracle z dopiskiem - "Oracle" z 1.2.6 (ojdbc14) mialby te sama nazwe co nowy wpis
      String legacy = stringManager.getString("SchemaEditDialog-legacy-driver").replace("'", "''");
      queryDrivers.setSqlText("select drv_id, case when coalesce(drv_type_name, '') = 'Oracle' and drv_id <> '" + OracleConnect.driverId + "' " +
        "then drv_name || ' (" + legacy + ")' else drv_name end drv_name, drv_type_name, drv_url_template, drv_class_name from drivers " +
        "where (drv_usr_id = :drv_usr_id or drv_usr_id is null) " +
        "and (coalesce(drv_type_name, '') <> 'Oracle' or drv_id = :drv_oracle or drv_id = :drv_current " +
        "or not exists (select 1 from drivers d2 where d2.drv_id = :drv_oracle2)) " +
        "order by drv_name, drv_id");
      queryDrivers.paramByName("drv_usr_id").setString(Application.get().getUserId());
      queryDrivers.paramByName("drv_oracle").setString(OracleConnect.driverId);
      queryDrivers.paramByName("drv_oracle2").setString(OracleConnect.driverId);
      queryDrivers.paramByName("drv_current").setString(currentDrvId);
      queryDrivers.open();
      if (newSchema && queryDrivers.locate("drv_id", new Variant(OracleConnect.driverId))) {
        schema.fieldByName("SCH_DRV_ID").setString(OracleConnect.driverId);
      }
      comboSchDrvId.setModel(new QueryComboBoxModel(queryDrivers, "drv_id"));
      comboSchDrvId.setRenderer(new QueryListCellRenderer(queryDrivers, "drv_id", "drv_name"));
      comboSchDrvId.addItemListener(new ItemListener() {
        @Override
        public void itemStateChanged(ItemEvent e) {
          if (e.getStateChange() == ItemEvent.SELECTED) {
            try {
              if (queryDrivers.locate("drv_id", new Variant(e.getItem()))) {
                labelDrvUrlTemplate.setText(queryDrivers.fieldByName("drv_url_template").getString());
                setSettingsVisible(queryDrivers.fieldByName("drv_type_name").getString());
              }
              else {
                labelDrvUrlTemplate.setText(" ");
              }
              updateDriverCard();
            } catch (Exception ex) {
              ExceptionUtil.processException(ex);
            }
          }
        }
      });
    } catch(Exception e) {
      ExceptionUtil.processException(e);
    }

    // ustawienia wtyczek - przed schemaLink.updateComponents
    SchemaSettingsProvider[] sspa = Application.get().getServiceArray(SchemaSettingsProvider.class);
    if (sspa != null) {
      for (SchemaSettingsProvider ssp : sspa) {
        addSettings(ssp);
      }
    }

    initGeneralPanel();
    schemaLink.updateComponents(schema);
    // I26: ustawienia tunelu SSH (orbada.ssh.* we wlasnosciach uzytkownika) w zakladce SSH - pole tekstowe
    // "Inne parametry" pokazuje pozostale wlasnosci, bez hasel SSH
    sshPanel = new SshTunnelPanel();
    String userProperties = textUserProperties.getText();
    sshPanel.setConfig(SshTunnel.Config.fromText(userProperties));
    textUserProperties.setText(SshTunnel.stripText(userProperties));
    tabbetSettings.insertTab(stringManager.getString("SshTunnelPanel-tab"), null, sshPanel, null, 1);
    sshPanel.getTestButton().addActionListener(new java.awt.event.ActionListener() {
      public void actionPerformed(java.awt.event.ActionEvent e) {
        testSsh();
      }
    });
    checkPublicSchema.setEnabled(Application.get().isUserAdmin());
    checkPublicSchema.setSelected(schema.getUsrId() == null);
    initializing = false;
    updateDriverCard();
    tabbetSettings.addChangeListener(new javax.swing.event.ChangeListener() {
      public void stateChanged(javax.swing.event.ChangeEvent e) {
        if (!oracleMode) {
          return;
        }
        if (tabbetSettings.getSelectedIndex() != 0) {
          // zakladka Parametry JDBC pokazuje wlasnosci ustawione przez panel Oracle (rola, TNS, wallet)
          syncOracle();
        }
        else if (!textProperties.getText().equals(lastSyncedProperties)) {
          // wlasnosci zmienione recznie - rola i katalogi z nich
          oraclePanel.setSpec(OracleConnect.parse(OracleConnect.buildUrl(oraclePanel.getSpec()), textProperties.getText()));
          lastSyncedProperties = textProperties.getText();
        }
      }
    });

    getRootPane().setDefaultButton(buttonOk);
    getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(cmCancel.getShortCut(), "cmCancel");
    getRootPane().getActionMap().put("cmCancel", cmCancel);

    SwingUtil.setButtonSizesTheSame(new AbstractButton[] {buttonOk, buttonCancel, buttonTest, buttonIcon, buttonAddJdbcProperty, buttonAddUserProperty});
    updateIcon();
    pack();
    SwingUtil.centerWithinScreen(this);
  }

  /**
   * F15: zakladka Ogolne od nowa (GridBag zamiast ukladu z NetBeans): nazwa, sterownik, uzytkownik i haslo, pod
   * nimi pola zalezne od sterownika - dla "Oracle" OracleConnectionPanel, dla pozostalych serwer/baza/port/URL.
   */
  private void initGeneralPanel() {
    javax.swing.JPanel general = new javax.swing.JPanel(new java.awt.GridBagLayout());
    general.setBorder(javax.swing.BorderFactory.createEmptyBorder(10, 10, 10, 10));
    int y = 0;
    generalRow(general, y++, jLabel1, textSchName);
    generalRow(general, y++, jLabel2, comboSchDrvId);
    generalRow(general, y++, jLabel4, textSchUser);
    generalRow(general, y++, jLabel5, textSchPassword);

    fixWidth(textSchUrl);
    fixWidth(textSchDatabase);
    javax.swing.JPanel generic = new javax.swing.JPanel(new java.awt.GridBagLayout());
    generic.setOpaque(false);
    int g = 0;
    generalRow(generic, g++, jLabel3, textSchHost);
    generalRow(generic, g++, jLabel6, panelDatabase);
    javax.swing.JPanel port = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
    port.setOpaque(false);
    textSchPort.setPreferredSize(new java.awt.Dimension(112, textSchPort.getPreferredSize().height));
    port.add(textSchPort);
    generalRow(generic, g++, jLabel7, port);
    generalRow(generic, g++, null, labelDrvUrlTemplate);
    javax.swing.JPanel url = new javax.swing.JPanel(new java.awt.BorderLayout(4, 0));
    url.setOpaque(false);
    url.add(textSchUrl, java.awt.BorderLayout.CENTER);
    url.add(jButton1, java.awt.BorderLayout.EAST);
    generalRow(generic, g++, jLabel8, url);

    oraclePanel = new OracleConnectionPanel();
    panelDriverCards = new javax.swing.JPanel(new java.awt.CardLayout());
    panelDriverCards.setOpaque(false);
    panelDriverCards.add(generic, "generic");
    panelDriverCards.add(oraclePanel, "oracle");
    java.awt.GridBagConstraints c = new java.awt.GridBagConstraints();
    c.gridx = 0;
    c.gridy = y++;
    c.gridwidth = 2;
    // bez weightx: element na dwie kolumny oddawalby zapas szerokosci takze kolumnie etykiet
    c.fill = java.awt.GridBagConstraints.HORIZONTAL;
    c.anchor = java.awt.GridBagConstraints.NORTH;
    general.add(panelDriverCards, c);
    generalRow(general, y++, null, checkSchAutoCommit);
    generalRow(general, y++, null, checkPublicSchema);
    c = new java.awt.GridBagConstraints();
    c.gridy = y;
    c.weighty = 1;
    general.add(javax.swing.Box.createVerticalGlue(), c);
    tabbetSettings.setComponentAt(0, general);
  }

  private static void generalRow(javax.swing.JPanel panel, int y, javax.swing.JLabel label, JComponent field) {
    java.awt.GridBagConstraints c = new java.awt.GridBagConstraints();
    c.gridx = 0;
    c.gridy = y;
    c.anchor = java.awt.GridBagConstraints.LINE_END;
    c.insets = new java.awt.Insets(2, 0, 2, 6);
    if (label == null) {
      label = new javax.swing.JLabel();
    }
    label.setHorizontalAlignment(javax.swing.SwingConstants.RIGHT);
    label.setPreferredSize(new java.awt.Dimension(labelWidth, label.getPreferredSize().height));
    label.setMinimumSize(label.getPreferredSize());
    fixWidth(field);
    panel.add(label, c);
    c = new java.awt.GridBagConstraints();
    c.gridx = 1;
    c.gridy = y;
    c.weightx = 1;
    c.anchor = java.awt.GridBagConstraints.LINE_START;
    c.fill = java.awt.GridBagConstraints.HORIZONTAL;
    c.insets = new java.awt.Insets(2, 0, 2, 0);
    panel.add(field, c);
  }

  /**
   * Pole tekstowe bez liczby kolumn ma szerokosc tekstu - dlugi URL poszerzalby okno, a za waski panel GridBag
   * sciska etykiety; stala szerokosc preferowana, pole i tak wypelnia wiersz
   */
  static void fixWidth(JComponent field) {
    if (field instanceof javax.swing.JTextField && ((javax.swing.JTextField)field).getColumns() == 0) {
      ((javax.swing.JTextField)field).setColumns(20);
    }
  }

  /** F15: pola wedlug wybranego sterownika; przejscie na "Oracle" i z powrotem przenosi host/baze/URL */
  private void updateDriverCard() {
    if (initializing) {
      return;
    }
    boolean oracle = OracleConnect.driverId.equals(String.valueOf(comboSchDrvId.getSelectedItem()));
    if (oracle && !oracleMode) {
      String url = textSchUrl.getText().trim();
      OracleConnect.Spec s;
      if (url.regionMatches(true, 0, "jdbc:oracle:", 0, 12)) {
        s = OracleConnect.parse(url, textProperties.getText());
      }
      else {
        // nowe polaczenie albo URL innej bazy - z pol serwer, port, baza
        s = OracleConnect.parse("", textProperties.getText());
        s.host = textSchHost.getText().trim();
        if (textSchPort.getText().trim().length() > 0) {
          s.port = textSchPort.getText().trim();
        }
        s.database = textSchDatabase.getText().trim();
      }
      oraclePanel.setSpec(s);
      lastSyncedProperties = textProperties.getText();
    }
    else if (!oracle && oracleMode) {
      syncOracle();
    }
    oracleMode = oracle;
    ((java.awt.CardLayout)panelDriverCards.getLayout()).show(panelDriverCards, oracle ? "oracle" : "generic");
  }

  /** F15: stan panelu Oracle do pol zapisywanych w polaczeniu (URL, serwer, port, baza, wlasnosci JDBC) */
  private void syncOracle() {
    if (!oracleMode) {
      return;
    }
    OracleConnect.Spec s = oraclePanel.getSpec();
    textSchUrl.setText(OracleConnect.buildUrl(s));
    textSchHost.setText(oraclePanel.resolvedHost());
    textSchPort.setText(oraclePanel.resolvedPort());
    textSchDatabase.setText(s.kind == OracleConnect.Kind.URL ? "" : s.database);
    textProperties.setText(OracleConnect.applyProperties(textProperties.getText(), s));
    lastSyncedProperties = textProperties.getText();
  }

  /** F15: przy polaczeniu Oracle - komunikat o brakujacym polu albo null */
  private String validateOracle() {
    return oracleMode ? oraclePanel.validateSpec() : null;
  }

  // ORBADA Fuerteventura (F1): przycisk "TNS..." obok pola "Baza danych" - wybor aliasu z tnsnames.ora
  private void initTnsButton() {
    buttonTns = new javax.swing.JButton(stringManager.getString("SchemaEditDialog-tns"));
    buttonTns.setToolTipText(stringManager.getString("SchemaEditDialog-tns-hint"));
    buttonTns.setMargin(new java.awt.Insets(0, 6, 0, 6));
    buttonTns.addActionListener(new java.awt.event.ActionListener() {
      public void actionPerformed(java.awt.event.ActionEvent e) {
        selectTnsAlias();
      }
    });
    buttonWallet = new javax.swing.JButton(stringManager.getString("SchemaEditDialog-wallet"));
    buttonWallet.setToolTipText(stringManager.getString("SchemaEditDialog-wallet-hint"));
    buttonWallet.setMargin(new java.awt.Insets(0, 6, 0, 6));
    buttonWallet.addActionListener(new java.awt.event.ActionListener() {
      public void actionPerformed(java.awt.event.ActionEvent e) {
        selectWallet();
      }
    });
    panelOracleButtons = new javax.swing.JPanel(new java.awt.GridLayout(1, 2, 4, 0));
    panelOracleButtons.setOpaque(false);
    panelOracleButtons.add(buttonTns);
    panelOracleButtons.add(buttonWallet);
    panelOracleButtons.setVisible(false);
    // pole w panelu z przyciskiem; baseline z pola, zeby GroupLayout dalej wyrownywal je z etykieta
    panelDatabase = new javax.swing.JPanel(new java.awt.BorderLayout(4, 0)) {
      @Override
      public int getBaseline(int width, int height) {
        // BorderLayout: pole (CENTER) zajmuje cala wysokosc panelu od y = 0, szerokosc bez przycisku (EAST)
        int fieldWidth = width - (panelOracleButtons.isVisible() ? panelOracleButtons.getPreferredSize().width + 4 : 0);
        return textSchDatabase.getBaseline(Math.max(0, fieldWidth), height);
      }
      @Override
      public java.awt.Component.BaselineResizeBehavior getBaselineResizeBehavior() {
        return java.awt.Component.BaselineResizeBehavior.CONSTANT_ASCENT;
      }
    };
    panelDatabase.setOpaque(false);
    panelDatabase.add(textSchDatabase, java.awt.BorderLayout.CENTER);
    panelDatabase.add(panelOracleButtons, java.awt.BorderLayout.EAST);
  }

  /** @return true, gdy wybrano alias */
  private boolean selectTnsAlias() {
    Properties props = new Properties();
    try {
      props.load(new java.io.StringReader(textProperties.getText()));
    } catch (Exception ex) {
      // niepoprawny tekst wlasnosci - szukamy bez oracle.net.tns_admin
    }
    TnsAliasDialog.Result r = TnsAliasDialog.show(this, props, textSchDatabase.getText().trim());
    if (r == null) {
      return false;
    }
    textSchDatabase.setText(r.alias);
    if (r.tnsAdmin != null) {
      // ukosniki zamiast "\" - w formacie Properties backslash jest znakiem ucieczki
      textProperties.setText(setPropertyLine(textProperties.getText(), TnsNames.tnsAdminProperty, r.tnsAdmin.getAbsolutePath().replace('\\', '/')));
    }
    selectTnsDriver();
    try {
      schemaLink.updateRecord(schema);
      textSchUrl.setText(schema.replacePatts(labelDrvUrlTemplate.getText()));
    } catch (Exception ex) {
      ExceptionUtil.processException(ex);
    }
    return true;
  }

  // ORBADA Fuerteventura (F2): przycisk "Wallet..." - katalog Oracle Wallet (cwallet.sso) we wlasnosciach JDBC
  private void selectWallet() {
    Properties props = new Properties();
    try {
      props.load(new java.io.StringReader(textProperties.getText()));
    } catch (Exception ex) {
      // niepoprawny tekst wlasnosci - zaczynamy od katalogu TNS
    }
    String start = props.getProperty(TnsNames.tnsAdminProperty);
    javax.swing.JFileChooser chooser = new javax.swing.JFileChooser(start);
    chooser.setFileSelectionMode(javax.swing.JFileChooser.DIRECTORIES_ONLY);
    chooser.setDialogTitle(stringManager.getString("SchemaEditDialog-wallet-select"));
    if (chooser.showOpenDialog(this) != javax.swing.JFileChooser.APPROVE_OPTION) {
      return;
    }
    File dir = chooser.getSelectedFile();
    if (!new File(dir, "cwallet.sso").isFile()) {
      // ewallet.p12 bez cwallet.sso wymagaloby hasla walleta we wlasnosciach - nie zapisujemy hasel jawnym tekstem
      MessageBox.show(this, stringManager.getString("SchemaEditDialog-wallet"),
        String.format(stringManager.getString("SchemaEditDialog-wallet-no-sso"), dir.getAbsolutePath()), ModalResult.OK, MessageBox.ERROR);
      return;
    }
    // sama sciezka katalogu, nie deskryptor (SOURCE=...(DIRECTORY=...)): w deskryptorze ojdbc11 po cichu pomija
    // wallet, gdy sciezka ma nawiasy (np. "Program Files (x86)") albo jest w cudzyslowie (sprawdzone na 23.26)
    String path = dir.getAbsolutePath().replace('\\', '/');
    String text = setPropertyLine(textProperties.getText(), "oracle.net.wallet_location", path);
    boolean hasTns = new File(dir, TnsNames.fileName).isFile();
    if (hasTns) {
      // wallet z tnsnames.ora (np. Autonomous Database) - aliasy z tego samego katalogu
      text = setPropertyLine(text, TnsNames.tnsAdminProperty, path);
    }
    textProperties.setText(text);
    if (hasTns && !selectTnsAlias()) {
      return; // wybor aliasu anulowany - bez komunikatu o gotowym polaczeniu
    }
    MessageBox.show(this, stringManager.getString("SchemaEditDialog-wallet"),
      stringManager.getString("SchemaEditDialog-wallet-info"), ModalResult.OK, MessageBox.INFORMATION);
  }

  /** Gdy wybrany sterownik nie laczy po aliasie, przelacza na sterownik z URL jdbc:oracle:thin:@{database} */
  private void selectTnsDriver() {
    if (labelDrvUrlTemplate.getText().trim().endsWith("@{database}")) {
      return;
    }
    try {
      for (int i = 0; i < queryDrivers.getRecordCount(); i++) {
        pl.mpak.usedb.core.CacheRecord rec = queryDrivers.getRecord(i);
        if ("jdbc:oracle:thin:@{database}".equals(rec.getField("drv_url_template").getValue().getString())) {
          // elementy modelu to Variant (QueryComboBoxModel) - wybor po indeksie, nie przez equals ze Stringiem
          String drvId = rec.getField("drv_id").getValue().getString();
          for (int j = 0; j < comboSchDrvId.getItemCount(); j++) {
            if (drvId.equals(String.valueOf(comboSchDrvId.getItemAt(j)))) {
              comboSchDrvId.setSelectedIndex(j);
              return;
            }
          }
          return;
        }
      }
    } catch (Exception ex) {
      ExceptionUtil.processException(ex);
    }
  }

  /** Ustawia klucz=wartosc w tekscie w formacie Properties, usuwajac wczesniejsze wpisy tego klucza i puste linie */
  static String setPropertyLine(String text, String key, String value) {
    StringBuilder sb = new StringBuilder();
    for (String line : text.split("\r?\n", -1)) {
      String t = line.trim();
      int sep = -1;
      for (int i = 0; i < t.length(); i++) {
        char c = t.charAt(i);
        if (c == '=' || c == ':' || Character.isWhitespace(c)) {
          sep = i;
          break;
        }
      }
      String k = sep < 0 ? t : t.substring(0, sep);
      if (t.length() == 0 || k.equals(key)) {
        continue;
      }
      sb.append(line).append('\n');
    }
    sb.append(key).append('=').append(value);
    return sb.toString();
  }

  private void addSettings(SchemaSettingsProvider ssp) {
    Component c = ssp.getSettingsComponent(schema.getSchId());
    settinsList.add(new SchemaSetting(ssp, c));
  }

  private void setSettingsVisible(String driverType) {
    panelOracleButtons.setVisible("Oracle".equalsIgnoreCase(driverType));
    for (SchemaSetting ss : settinsList) {
      if (ss.settings.isForDriverType(driverType)) {
        tabbetSettings.addTab(ss.settings.getDescription(), ss.settings.getIcon(), ss.component);
      }
      else {
        tabbetSettings.remove(ss.component);
      }
    }
  }

  private void applySettings() {
    for (SchemaSetting ss : settinsList) {
      if (ss.component instanceof ISettingsComponent) {
        ISettingsComponent isc = (ISettingsComponent)ss.component;
        try {
          if (ss.component.isVisible()) {
            isc.applySettings();
          }
          else {
            isc.cancelSettings();
          }
        }
        catch (Throwable e) {
          ExceptionUtil.processException(e);
          MessageBox.show(this, stringManager.getString("error"), e.getMessage(), ModalResult.OK, MessageBox.ERROR);
        }
      }
    }
  }

  private void cancelSettings() {
    for (SchemaSetting ss : settinsList) {
      if (ss.component instanceof ISettingsComponent) {
        ISettingsComponent isc = (ISettingsComponent)ss.component;
        try {
          isc.cancelSettings();
        }
        catch (Throwable e) {
          ExceptionUtil.processException(e);
          MessageBox.show(this, stringManager.getString("error"), e.getMessage(), ModalResult.OK, MessageBox.ERROR);
        }
      }
    }
  }

  public int getModalResult() {
    return modalResult;
  }
  
  private void updateIcon() {
    if (schema.fieldByName("sch_icon").getValue().isNullValue()) {
      cmSelectIcon.setSmallIcon(null);
    }
    else {
      try {
        cmSelectIcon.setSmallIcon(new ImageIcon(schema.fieldByName("sch_icon").getValue().getBinary()));
      } catch (Exception ex) {
        ExceptionUtil.processException(ex);
      }
    }
  }
  
  @Override
  public void dispose() {
    settinsList.clear();
    queryDrivers.close();
    super.dispose();
  }
  
  /** Pola okna do rekordu; I26: wlasnosci uzytkownika = pole "Inne parametry" + ustawienia z zakladki SSH */
  private void updateRecord() throws UseDBException {
    schemaLink.updateRecord(schema);
    String text = sshPanel.getConfig().toText(textUserProperties.getText());
    if (text.trim().isEmpty()) {
      schema.setUserProperties((Properties)null);
    } else {
      schema.setUserProperties(text);
    }
  }

  /** I26: przycisk "Sprawdz SSH" - samo logowanie do serwera SSH (bez bazy) */
  private void testSsh() {
    final SshTunnel.Config config = sshPanel.getConfig();
    String error = config.validate();
    if (error != null) {
      MessageBox.show(this, stringManager.getString("error"), error, ModalResult.OK, MessageBox.ERROR);
      return;
    }
    TaskPool.getTaskPool().addTask(new Task(stringManager.getString("SshTunnelPanel-testing")) {
      @Override
      public void run() {
        WaitDialog.showWaitDialog(getDescription(), 100);
        try {
          SshTunnel tunnel = SshTunnel.open(config, null, 0, SwingSshPrompter.knownHostsFile(), new SwingSshPrompter());
          final String version = tunnel.getServerVersion();
          tunnel.close();
          WaitDialog.hideWaitDialog();
          java.awt.EventQueue.invokeLater(new Runnable() {
            @Override
            public void run() {
              MessageBox.show(SchemaEditDialog.this, stringManager.getString("SchemaEditDialog-success"),
                String.format(stringManager.getString("SshTunnelPanel-test-ok"), version), ModalResult.OK, MessageBox.INFORMATION);
            }
          });
        } catch (final Throwable ex) {
          WaitDialog.hideWaitDialog();
          java.awt.EventQueue.invokeLater(new Runnable() {
            @Override
            public void run() {
              MessageBox.show(SchemaEditDialog.this, stringManager.getString("error"), ex.getMessage(), ModalResult.OK, MessageBox.ERROR);
            }
          });
        }
      }
    });
  }

  private void updateSchema() throws Exception {
    String oracleError = validateOracle();
    if (oracleError != null) {
      throw new Exception(oracleError);
    }
    String sshError = sshPanel.getConfig().validate();
    if (sshError != null) {
      throw new Exception(sshError);
    }
    syncOracle();
    updateRecord();
    if (checkPublicSchema.isSelected()) {
      schema.setUsrId(null);
    }
    else if (schema.getUsrId() == null) {
      schema.setUsrId(Application.get().getUserId());
    }
    if (schema.isChanged()) {
      if (sch_id == null) {
        schema.applyInsert();
        sch_id = schema.getSchId();
      } else {
        schema.applyUpdate();
      }
    }
    applySettings();
  }
  
  /** This method is called from within the constructor to
   * initialize the form.
   * WARNING: Do NOT modify this code. The content of this method is
   * always regenerated by the Form Editor.
   */
  // <editor-fold defaultstate="collapsed" desc="Generated Code">//GEN-BEGIN:initComponents
  private void initComponents() {

    cmOk = new pl.mpak.sky.gui.swing.Action();
    cmCancel = new pl.mpak.sky.gui.swing.Action();
    cmRefreshUrl = new pl.mpak.sky.gui.swing.Action();
    cmSelectIcon = new pl.mpak.sky.gui.swing.Action();
    cmTest = new pl.mpak.sky.gui.swing.Action();
    cmAddJdbcProperty = new pl.mpak.sky.gui.swing.Action();
    cmAddUserProperties = new pl.mpak.sky.gui.swing.Action();
    tabbetSettings = new javax.swing.JTabbedPane();
    jPanel2 = new javax.swing.JPanel();
    jLabel1 = new javax.swing.JLabel();
    textSchName = new pl.mpak.sky.gui.swing.comp.TextField();
    jLabel2 = new javax.swing.JLabel();
    comboSchDrvId = new pl.mpak.sky.gui.swing.comp.ComboBox();
    jLabel3 = new javax.swing.JLabel();
    textSchHost = new pl.mpak.sky.gui.swing.comp.TextField();
    jLabel4 = new javax.swing.JLabel();
    textSchUser = new pl.mpak.sky.gui.swing.comp.TextField();
    jLabel5 = new javax.swing.JLabel();
    textSchPassword = new javax.swing.JPasswordField();
    jLabel6 = new javax.swing.JLabel();
    textSchDatabase = new pl.mpak.sky.gui.swing.comp.TextField();
    jLabel7 = new javax.swing.JLabel();
    textSchPort = new pl.mpak.sky.gui.swing.comp.TextField();
    labelDrvUrlTemplate = new javax.swing.JLabel();
    jLabel8 = new javax.swing.JLabel();
    textSchUrl = new pl.mpak.sky.gui.swing.comp.TextField();
    jButton1 = new javax.swing.JButton();
    checkSchAutoCommit = new javax.swing.JCheckBox();
    checkPublicSchema = new javax.swing.JCheckBox();
    jPanel3 = new javax.swing.JPanel();
    jScrollPane1 = new javax.swing.JScrollPane();
    textProperties = new pl.mpak.sky.gui.swing.comp.TextArea();
    jLabel10 = new javax.swing.JLabel();
    buttonAddJdbcProperty = new javax.swing.JButton();
    jPanel1 = new javax.swing.JPanel();
    buttonAddUserProperty = new javax.swing.JButton();
    jLabel11 = new javax.swing.JLabel();
    jScrollPane2 = new javax.swing.JScrollPane();
    textUserProperties = new pl.mpak.sky.gui.swing.comp.TextArea();
    buttonTest = new javax.swing.JButton();
    buttonIcon = new javax.swing.JButton();
    buttonOk = new javax.swing.JButton();
    buttonCancel = new javax.swing.JButton();

    cmOk.setShortCut(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, 0));
    cmOk.setText(stringManager.getString("cmOk-text")); // NOI18N
    cmOk.addActionListener(new java.awt.event.ActionListener() {
      public void actionPerformed(java.awt.event.ActionEvent evt) {
        cmOkActionPerformed(evt);
      }
    });

    cmCancel.setShortCut(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0));
    cmCancel.setText(stringManager.getString("cmCancel-text")); // NOI18N
    cmCancel.addActionListener(new java.awt.event.ActionListener() {
      public void actionPerformed(java.awt.event.ActionEvent evt) {
        cmCancelActionPerformed(evt);
      }
    });

    cmRefreshUrl.setSmallIcon(pl.mpak.sky.gui.swing.ImageManager.getImage("/pl/mpak/res/icons/refresh16.gif")); // NOI18N
    cmRefreshUrl.setTooltip(stringManager.getString("SchemaEditDialog-cmRefreshUrl-hint")); // NOI18N
    cmRefreshUrl.addActionListener(new java.awt.event.ActionListener() {
      public void actionPerformed(java.awt.event.ActionEvent evt) {
        cmRefreshUrlActionPerformed(evt);
      }
    });

    cmSelectIcon.setActionCommandKey("cmSelectIcon");
    cmSelectIcon.setText(stringManager.getString("SchemaEditDialog-cmSelectIcon-text")); // NOI18N
    cmSelectIcon.addActionListener(new java.awt.event.ActionListener() {
      public void actionPerformed(java.awt.event.ActionEvent evt) {
        cmSelectIconActionPerformed(evt);
      }
    });

    cmTest.setText(stringManager.getString("SchemaEditDialog-cmTest-text")); // NOI18N
    cmTest.addActionListener(new java.awt.event.ActionListener() {
      public void actionPerformed(java.awt.event.ActionEvent evt) {
        cmTestActionPerformed(evt);
      }
    });

    cmAddJdbcProperty.setActionCommandKey("cmAddJdbcProperty");
    cmAddJdbcProperty.setText(stringManager.getString("SchemaEditDialog-cmAddJdbcProperty-text")); // NOI18N
    cmAddJdbcProperty.addActionListener(new java.awt.event.ActionListener() {
      public void actionPerformed(java.awt.event.ActionEvent evt) {
        cmAddJdbcPropertyActionPerformed(evt);
      }
    });

    cmAddUserProperties.setActionCommandKey("cmAddUserProperties");
    cmAddUserProperties.setText(stringManager.getString("SchemaEditDialog-cmAddUserProperties-text")); // NOI18N
    cmAddUserProperties.addActionListener(new java.awt.event.ActionListener() {
      public void actionPerformed(java.awt.event.ActionEvent evt) {
        cmAddUserPropertiesActionPerformed(evt);
      }
    });

    setDefaultCloseOperation(javax.swing.WindowConstants.DISPOSE_ON_CLOSE);
    setTitle(stringManager.getString("SchemaEditDialog-title")); // NOI18N
    setModal(true);

    tabbetSettings.setFocusable(false);

    jLabel1.setHorizontalAlignment(javax.swing.SwingConstants.RIGHT);
    jLabel1.setLabelFor(textSchName);
    jLabel1.setText(stringManager.getString("SchemaEditDialog-schema-name-dd")); // NOI18N

    textSchName.setToolTipText(stringManager.getString("SchemaEditDilalog-sch_name-hint")); // NOI18N

    jLabel2.setHorizontalAlignment(javax.swing.SwingConstants.RIGHT);
    jLabel2.setLabelFor(comboSchDrvId);
    jLabel2.setText(stringManager.getString("SchemaEditDialog-driver-dd")); // NOI18N

    jLabel3.setHorizontalAlignment(javax.swing.SwingConstants.RIGHT);
    jLabel3.setLabelFor(textSchHost);
    jLabel3.setText(stringManager.getString("SchemaEditDialog-host-dd")); // NOI18N

    jLabel4.setHorizontalAlignment(javax.swing.SwingConstants.RIGHT);
    jLabel4.setLabelFor(textSchUser);
    jLabel4.setText(stringManager.getString("SchemaEditDialog-user-dd")); // NOI18N

    jLabel5.setHorizontalAlignment(javax.swing.SwingConstants.RIGHT);
    jLabel5.setLabelFor(textSchPassword);
    jLabel5.setText(stringManager.getString("SchemaEditDialog-password-dd")); // NOI18N

    jLabel6.setHorizontalAlignment(javax.swing.SwingConstants.RIGHT);
    jLabel6.setLabelFor(textSchDatabase);
    jLabel6.setText(stringManager.getString("SchemaEditDialog-database-dd")); // NOI18N

    jLabel7.setHorizontalAlignment(javax.swing.SwingConstants.RIGHT);
    jLabel7.setLabelFor(textSchPort);
    jLabel7.setText(stringManager.getString("SchemaEditDialog-port-dd")); // NOI18N

    labelDrvUrlTemplate.setText(" ");

    jLabel8.setHorizontalAlignment(javax.swing.SwingConstants.RIGHT);
    jLabel8.setLabelFor(textSchUrl);
    jLabel8.setText(stringManager.getString("SchemaEditDialog-url-dd")); // NOI18N

    jButton1.setAction(cmRefreshUrl);

    checkSchAutoCommit.setText(stringManager.getString("SchemaEditDialog-auto-commit")); // NOI18N

    checkPublicSchema.setText(stringManager.getString("SchemaEditDialog-all-show-schema")); // NOI18N

    javax.swing.GroupLayout jPanel2Layout = new javax.swing.GroupLayout(jPanel2);
    jPanel2.setLayout(jPanel2Layout);
    jPanel2Layout.setHorizontalGroup(
      jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
      .addGroup(jPanel2Layout.createSequentialGroup()
        .addContainerGap()
        .addGroup(jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING, false)
          .addComponent(jLabel8, javax.swing.GroupLayout.DEFAULT_SIZE, 164, Short.MAX_VALUE)
          .addComponent(jLabel7, javax.swing.GroupLayout.DEFAULT_SIZE, 164, Short.MAX_VALUE)
          .addComponent(jLabel6, javax.swing.GroupLayout.DEFAULT_SIZE, 164, Short.MAX_VALUE)
          .addComponent(jLabel5, javax.swing.GroupLayout.DEFAULT_SIZE, 164, Short.MAX_VALUE)
          .addComponent(jLabel4, javax.swing.GroupLayout.DEFAULT_SIZE, 164, Short.MAX_VALUE)
          .addComponent(jLabel3, javax.swing.GroupLayout.DEFAULT_SIZE, 164, Short.MAX_VALUE)
          .addComponent(jLabel2, javax.swing.GroupLayout.DEFAULT_SIZE, 164, Short.MAX_VALUE)
          .addComponent(jLabel1, javax.swing.GroupLayout.DEFAULT_SIZE, 164, Short.MAX_VALUE))
        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
        .addGroup(jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
          .addComponent(checkPublicSchema)
          .addComponent(labelDrvUrlTemplate, javax.swing.GroupLayout.DEFAULT_SIZE, 333, Short.MAX_VALUE)
          .addComponent(comboSchDrvId, javax.swing.GroupLayout.DEFAULT_SIZE, 333, Short.MAX_VALUE)
          .addComponent(textSchPort, javax.swing.GroupLayout.PREFERRED_SIZE, 112, javax.swing.GroupLayout.PREFERRED_SIZE)
          .addComponent(checkSchAutoCommit, javax.swing.GroupLayout.Alignment.TRAILING, javax.swing.GroupLayout.DEFAULT_SIZE, 333, Short.MAX_VALUE)
          .addGroup(jPanel2Layout.createSequentialGroup()
            .addComponent(textSchUrl, javax.swing.GroupLayout.DEFAULT_SIZE, 304, Short.MAX_VALUE)
            .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
            .addComponent(jButton1, javax.swing.GroupLayout.PREFERRED_SIZE, 23, javax.swing.GroupLayout.PREFERRED_SIZE))
          .addComponent(textSchName, javax.swing.GroupLayout.Alignment.TRAILING, javax.swing.GroupLayout.DEFAULT_SIZE, 333, Short.MAX_VALUE)
          .addComponent(textSchHost, javax.swing.GroupLayout.Alignment.TRAILING, javax.swing.GroupLayout.DEFAULT_SIZE, 333, Short.MAX_VALUE)
          .addGroup(jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.TRAILING, false)
            .addComponent(textSchPassword, javax.swing.GroupLayout.Alignment.LEADING)
            .addComponent(textSchUser, javax.swing.GroupLayout.Alignment.LEADING, javax.swing.GroupLayout.PREFERRED_SIZE, 212, javax.swing.GroupLayout.PREFERRED_SIZE))
          .addComponent(textSchDatabase, javax.swing.GroupLayout.Alignment.TRAILING, javax.swing.GroupLayout.DEFAULT_SIZE, 333, Short.MAX_VALUE))
        .addContainerGap())
    );
    jPanel2Layout.setVerticalGroup(
      jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
      .addGroup(jPanel2Layout.createSequentialGroup()
        .addContainerGap()
        .addGroup(jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
          .addComponent(jLabel1)
          .addComponent(textSchName, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE))
        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
        .addGroup(jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
          .addComponent(comboSchDrvId, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
          .addComponent(jLabel2))
        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
        .addGroup(jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
          .addComponent(jLabel3)
          .addComponent(textSchHost, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE))
        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
        .addGroup(jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
          .addComponent(jLabel4)
          .addComponent(textSchUser, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE))
        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
        .addGroup(jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
          .addComponent(jLabel5)
          .addComponent(textSchPassword, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE))
        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
        .addGroup(jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
          .addComponent(jLabel6)
          .addComponent(textSchDatabase, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE))
        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
        .addGroup(jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
          .addComponent(textSchPort, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
          .addComponent(jLabel7))
        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
        .addComponent(labelDrvUrlTemplate)
        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
        .addGroup(jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.TRAILING)
          .addComponent(jButton1, javax.swing.GroupLayout.PREFERRED_SIZE, 23, javax.swing.GroupLayout.PREFERRED_SIZE)
          .addGroup(jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
            .addComponent(textSchUrl, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
            .addComponent(jLabel8)))
        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
        .addComponent(checkSchAutoCommit)
        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
        .addComponent(checkPublicSchema)
        .addContainerGap(55, Short.MAX_VALUE))
    );

    tabbetSettings.addTab(stringManager.getString("SchemaEditDialog-general"), jPanel2); // NOI18N

    textProperties.setColumns(20);
    textProperties.setRows(5);
    textProperties.setFont(new java.awt.Font("Courier New", 0, 12));
    jScrollPane1.setViewportView(textProperties);

    jLabel10.setText(stringManager.getString("SchemaEditDialog-jdbc-param-info-ext")); // NOI18N

    buttonAddJdbcProperty.setAction(cmAddJdbcProperty);
    buttonAddJdbcProperty.setPreferredSize(new java.awt.Dimension(85, 25));

    javax.swing.GroupLayout jPanel3Layout = new javax.swing.GroupLayout(jPanel3);
    jPanel3.setLayout(jPanel3Layout);
    jPanel3Layout.setHorizontalGroup(
      jPanel3Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
      .addGroup(javax.swing.GroupLayout.Alignment.TRAILING, jPanel3Layout.createSequentialGroup()
        .addContainerGap()
        .addGroup(jPanel3Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.TRAILING)
          .addGroup(javax.swing.GroupLayout.Alignment.LEADING, jPanel3Layout.createSequentialGroup()
            .addComponent(buttonAddJdbcProperty, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
            .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
            .addComponent(jLabel10, javax.swing.GroupLayout.DEFAULT_SIZE, 414, Short.MAX_VALUE))
          .addComponent(jScrollPane1, javax.swing.GroupLayout.DEFAULT_SIZE, 503, Short.MAX_VALUE))
        .addContainerGap())
    );
    jPanel3Layout.setVerticalGroup(
      jPanel3Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
      .addGroup(javax.swing.GroupLayout.Alignment.TRAILING, jPanel3Layout.createSequentialGroup()
        .addContainerGap()
        .addComponent(jScrollPane1, javax.swing.GroupLayout.DEFAULT_SIZE, 285, Short.MAX_VALUE)
        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
        .addGroup(jPanel3Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
          .addComponent(jLabel10)
          .addComponent(buttonAddJdbcProperty, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE))
        .addContainerGap())
    );

    tabbetSettings.addTab(stringManager.getString("SchemaEditDialog-jdbc-params"), jPanel3); // NOI18N

    buttonAddUserProperty.setAction(cmAddUserProperties);
    buttonAddUserProperty.setPreferredSize(new java.awt.Dimension(85, 25));

    jLabel11.setText(stringManager.getString("SchemaEditDialog-other-params-info-ext")); // NOI18N

    textUserProperties.setColumns(20);
    textUserProperties.setRows(5);
    textUserProperties.setFont(new java.awt.Font("Courier New", 0, 12));
    jScrollPane2.setViewportView(textUserProperties);

    javax.swing.GroupLayout jPanel1Layout = new javax.swing.GroupLayout(jPanel1);
    jPanel1.setLayout(jPanel1Layout);
    jPanel1Layout.setHorizontalGroup(
      jPanel1Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
      .addGroup(javax.swing.GroupLayout.Alignment.TRAILING, jPanel1Layout.createSequentialGroup()
        .addContainerGap()
        .addGroup(jPanel1Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.TRAILING)
          .addComponent(jScrollPane2, javax.swing.GroupLayout.Alignment.LEADING, javax.swing.GroupLayout.DEFAULT_SIZE, 503, Short.MAX_VALUE)
          .addGroup(jPanel1Layout.createSequentialGroup()
            .addComponent(buttonAddUserProperty, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
            .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
            .addComponent(jLabel11, javax.swing.GroupLayout.DEFAULT_SIZE, 414, Short.MAX_VALUE)))
        .addContainerGap())
    );
    jPanel1Layout.setVerticalGroup(
      jPanel1Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
      .addGroup(javax.swing.GroupLayout.Alignment.TRAILING, jPanel1Layout.createSequentialGroup()
        .addContainerGap()
        .addComponent(jScrollPane2, javax.swing.GroupLayout.DEFAULT_SIZE, 271, Short.MAX_VALUE)
        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
        .addGroup(jPanel1Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
          .addComponent(jLabel11)
          .addComponent(buttonAddUserProperty, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE))
        .addContainerGap())
    );

    tabbetSettings.addTab(stringManager.getString("SchemaEditDialog-other-params"), jPanel1); // NOI18N

    buttonTest.setAction(cmTest);
    buttonTest.setMargin(new java.awt.Insets(2, 2, 2, 2));
    buttonTest.setPreferredSize(new java.awt.Dimension(85, 25));

    buttonIcon.setAction(cmSelectIcon);
    buttonIcon.setMargin(new java.awt.Insets(2, 2, 2, 2));
    buttonIcon.setPreferredSize(new java.awt.Dimension(85, 25));

    buttonOk.setAction(cmOk);
    buttonOk.setMargin(new java.awt.Insets(2, 2, 2, 2));
    buttonOk.setPreferredSize(new java.awt.Dimension(85, 25));

    buttonCancel.setAction(cmCancel);
    buttonCancel.setMargin(new java.awt.Insets(2, 2, 2, 2));
    buttonCancel.setPreferredSize(new java.awt.Dimension(85, 25));

    javax.swing.GroupLayout layout = new javax.swing.GroupLayout(getContentPane());
    getContentPane().setLayout(layout);
    layout.setHorizontalGroup(
      layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
      .addGroup(javax.swing.GroupLayout.Alignment.TRAILING, layout.createSequentialGroup()
        .addContainerGap()
        .addGroup(layout.createParallelGroup(javax.swing.GroupLayout.Alignment.TRAILING)
          .addComponent(tabbetSettings, javax.swing.GroupLayout.DEFAULT_SIZE, 528, Short.MAX_VALUE)
          .addGroup(layout.createSequentialGroup()
            .addComponent(buttonTest, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
            .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
            .addComponent(buttonIcon, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
            .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED, 176, Short.MAX_VALUE)
            .addComponent(buttonOk, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
            .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
            .addComponent(buttonCancel, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)))
        .addContainerGap())
    );
    layout.setVerticalGroup(
      layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
      .addGroup(javax.swing.GroupLayout.Alignment.TRAILING, layout.createSequentialGroup()
        .addContainerGap()
        .addComponent(tabbetSettings, javax.swing.GroupLayout.DEFAULT_SIZE, 366, Short.MAX_VALUE)
        .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
        .addGroup(layout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
          .addComponent(buttonTest, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
          .addComponent(buttonIcon, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
          .addComponent(buttonCancel, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
          .addComponent(buttonOk, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE))
        .addContainerGap())
    );

    pack();
  }// </editor-fold>//GEN-END:initComponents

private void cmRefreshUrlActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cmRefreshUrlActionPerformed
  try {
    updateSchema();
    textSchUrl.setText(schema.replacePatts(labelDrvUrlTemplate.getText()));
  } catch (Exception ex) {
    MessageBox.show(this, stringManager.getString("error"), ex.getMessage(), ModalResult.OK, MessageBox.ERROR);
  }
}//GEN-LAST:event_cmRefreshUrlActionPerformed
  
private void cmCancelActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cmCancelActionPerformed
  modalResult = ModalResult.CANCEL;
  cancelSettings();
  dispose();
}//GEN-LAST:event_cmCancelActionPerformed

private void cmOkActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cmOkActionPerformed
  try {
    updateSchema();
    modalResult = ModalResult.OK;
    dispose();
  } catch (Exception ex) {
    ExceptionUtil.processException(ex);
    MessageBox.show(this, stringManager.getString("error"), ex.getMessage(), new int[] {ModalResult.OK});
  }
}//GEN-LAST:event_cmOkActionPerformed

private void cmSelectIconActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cmSelectIconActionPerformed
  if (!schema.fieldByName("sch_icon").getValue().isNullValue()) {
    switch (MessageBox.show(this, stringManager.getString("SchemaEditDialog-icon"), stringManager.getString("SchemaEditDialog-icon-selected-q"), ModalResult.YESNOCANCEL, MessageBox.QUESTION)) {
      case ModalResult.CANCEL:
        return;
      case ModalResult.YES: {
        schema.fieldByName("sch_icon").setValue(null);
        updateIcon();
        return;
      }
    }
  }
  File file = FileUtil.selectFileToOpen(this, new FileExtensionFilter[] {new FileExtensionFilter(stringManager.getString("SchemaEditDialog-pic-file"), new String[] {".jpg", ".jpeg", ".gif", ".png"})});
  if (file != null) {
    try {
      schema.fieldByName("sch_icon").setValue(new Variant(StreamUtil.stream2Array(new FileInputStream(file))));
      updateIcon();
    } catch (IOException ex) {
      MessageBox.show(this, stringManager.getString("error"), ex.getMessage(), new int[] {ModalResult.OK});
    }
  }
}//GEN-LAST:event_cmSelectIconActionPerformed

private void cmTestActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cmTestActionPerformed
    String oracleError = validateOracle();
    if (oracleError != null) {
      MessageBox.show(this, stringManager.getString("error"), oracleError, ModalResult.OK, MessageBox.ERROR);
      return;
    }
    String sshError = sshPanel.getConfig().validate();
    if (sshError != null) {
      MessageBox.show(this, stringManager.getString("error"), sshError, ModalResult.OK, MessageBox.ERROR);
      return;
    }
    syncOracle();
    try {
      updateRecord();
      TaskPool.getTaskPool().addTask(new Task(stringManager.getString("SchemaEditDialog-connection-testing")) {
        String url = textSchUrl.getText();
        String user = textSchUser.getText();
        String password = new String(textSchPassword.getPassword());
        @Override
        public void run() {
          WaitDialog.showWaitDialog(getDescription(), 100);
          try {
            ConnectionFactory cf = ConnectionFactory.createInstance(url, user, password, schema);
            Database database = cf.createDatabase(true);
            database.close();
            WaitDialog.hideWaitDialog();
            java.awt.EventQueue.invokeLater(new Runnable() {
              @Override
              public void run() {
                MessageBox.show(SchemaEditDialog.this, SchemaEditDialog.stringManager.getString("SchemaEditDialog-success"), SchemaEditDialog.stringManager.getString("SchemaEditDialog-test-success"), ModalResult.OK, MessageBox.INFORMATION);
              }
            });
          } catch (final Throwable ex) {
            WaitDialog.hideWaitDialog();
            ExceptionUtil.processException(ex);
            java.awt.EventQueue.invokeLater(new Runnable() {
              @Override
              public void run() {
                MessageBox.show(SchemaEditDialog.this, SchemaEditDialog.stringManager.getString("error"), ex.getMessage(), ModalResult.OK, MessageBox.ERROR);
              }
            });
          }
        }
      });
    } catch (UseDBException ex) {
      MessageBox.show(SchemaEditDialog.this, stringManager.getString("error"), ex.getMessage(), ModalResult.OK, MessageBox.ERROR);
    }
}//GEN-LAST:event_cmTestActionPerformed

private void cmAddJdbcPropertyActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cmAddJdbcPropertyActionPerformed
  try {
    syncOracle();
    schemaLink.updateRecord(schema);
    Driver driver = new Driver(InternalDatabase.get(), schema.getDrvId());
    java.sql.Driver sqlDriver = DriverClassLoaderManager.getDriver(
      driver.fieldByName("DRV_LIBRARY_SOURCE").getValue().toString(),
      driver.fieldByName("DRV_EXTRA_LIBRARY").getValue().toString(),
      driver.fieldByName("drv_class_name").getValue().toString());
    DriverPropertyInfo[] dpi = sqlDriver.getPropertyInfo(schema.replacePatts(driver.fieldByName("drv_url_template").getString()), new Properties());
    String[] propList = new String[dpi.length];
    for (int i=0; i<dpi.length; i++) {
      propList[i] = dpi[i].name;
    }
    String property = PropertyDialog.show(propList);
    if (property != null) {
      if (textProperties.getText().length() > 0) {
        textProperties.append("\n");
      }
      textProperties.append(property);
    }
  }
  catch (Exception ex) {
    MessageBox.show(SchemaEditDialog.this, stringManager.getString("error"), String.format(stringManager.getString("SchemaEditDialog-problem-on-load-driver"), new Object[] {ex.getMessage()}), ModalResult.OK, MessageBox.ERROR);
  }
}//GEN-LAST:event_cmAddJdbcPropertyActionPerformed

private void cmAddUserPropertiesActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cmAddUserPropertiesActionPerformed
  String property = PropertyDialog.show(Database.useDbParameters);
  if (property != null) {
    if (textUserProperties.getText().length() > 0) {
      textUserProperties.append("\n");
    }
    textUserProperties.append(property);
  }
}//GEN-LAST:event_cmAddUserPropertiesActionPerformed

  // Variables declaration - do not modify//GEN-BEGIN:variables
  private javax.swing.JButton buttonAddJdbcProperty;
  private javax.swing.JButton buttonAddUserProperty;
  private javax.swing.JButton buttonCancel;
  private javax.swing.JButton buttonIcon;
  private javax.swing.JButton buttonOk;
  private javax.swing.JButton buttonTest;
  private javax.swing.JCheckBox checkPublicSchema;
  private javax.swing.JCheckBox checkSchAutoCommit;
  private pl.mpak.sky.gui.swing.Action cmAddJdbcProperty;
  private pl.mpak.sky.gui.swing.Action cmAddUserProperties;
  private pl.mpak.sky.gui.swing.Action cmCancel;
  private pl.mpak.sky.gui.swing.Action cmOk;
  private pl.mpak.sky.gui.swing.Action cmRefreshUrl;
  private pl.mpak.sky.gui.swing.Action cmSelectIcon;
  private pl.mpak.sky.gui.swing.Action cmTest;
  private pl.mpak.sky.gui.swing.comp.ComboBox comboSchDrvId;
  private javax.swing.JButton jButton1;
  private javax.swing.JLabel jLabel1;
  private javax.swing.JLabel jLabel10;
  private javax.swing.JLabel jLabel11;
  private javax.swing.JLabel jLabel2;
  private javax.swing.JLabel jLabel3;
  private javax.swing.JLabel jLabel4;
  private javax.swing.JLabel jLabel5;
  private javax.swing.JLabel jLabel6;
  private javax.swing.JLabel jLabel7;
  private javax.swing.JLabel jLabel8;
  private javax.swing.JPanel jPanel1;
  private javax.swing.JPanel jPanel2;
  private javax.swing.JPanel jPanel3;
  private javax.swing.JScrollPane jScrollPane1;
  private javax.swing.JScrollPane jScrollPane2;
  private javax.swing.JLabel labelDrvUrlTemplate;
  private javax.swing.JTabbedPane tabbetSettings;
  private pl.mpak.sky.gui.swing.comp.TextArea textProperties;
  private pl.mpak.sky.gui.swing.comp.TextField textSchDatabase;
  private pl.mpak.sky.gui.swing.comp.TextField textSchHost;
  private pl.mpak.sky.gui.swing.comp.TextField textSchName;
  private javax.swing.JPasswordField textSchPassword;
  private pl.mpak.sky.gui.swing.comp.TextField textSchPort;
  private pl.mpak.sky.gui.swing.comp.TextField textSchUrl;
  private pl.mpak.sky.gui.swing.comp.TextField textSchUser;
  private pl.mpak.sky.gui.swing.comp.TextArea textUserProperties;
  // End of variables declaration//GEN-END:variables
  
  private final class SchemaSetting {
    private SchemaSettingsProvider settings;
    private Component component;

    public SchemaSetting(SchemaSettingsProvider settings, Component component) {
      this.settings = settings;
      this.component = component;
    }

  }

}

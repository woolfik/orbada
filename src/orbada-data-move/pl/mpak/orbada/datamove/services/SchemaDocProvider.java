package pl.mpak.orbada.datamove.services;

import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import pl.mpak.orbada.datamove.OrbadaDataMovePlugin;
import pl.mpak.orbada.datamove.schema.SchemaDocDialog;
import pl.mpak.orbada.universal.providers.UniversalActionProvider;
import pl.mpak.usedb.core.Database;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/**
 * ORBADA (I22): "Dokumentacja schematu (HTML)..." w menu Zapytanie edytora SQL - plik HTML z opisem tabel, kolumn,
 * kluczy, indeksow, widokow, sekwencji i kodu wybranego schematu (SchemaDocDialog).
 */
public class SchemaDocProvider extends UniversalActionProvider {

  private static final long serialVersionUID = 1L;

  private final static StringManager stringManager = StringManagerFactory.getStringManager(OrbadaDataMovePlugin.class);

  public SchemaDocProvider() {
    setText(stringManager.getString("SchemaDocProvider-text"));
    setSmallIcon(pl.mpak.sky.gui.swing.ImageManager.getImage("/pl/mpak/res/icons/reports.gif"));
    setActionCommandKey("SchemaDocProvider");
    addActionListener(createActionListener());
  }

  public boolean isForDatabase(Database database) {
    return database != null;
  }

  public boolean addToolButton() {
    return false;
  }

  public boolean addMenuItem() {
    return true;
  }

  public boolean addToEditor() {
    return false;
  }

  public String getDescription() {
    return stringManager.getString("SchemaDocProvider-description");
  }

  private ActionListener createActionListener() {
    return new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        if (accessibilities == null) {
          return;
        }
        Database database = accessibilities.getViewAccesibilities().getDatabase();
        new SchemaDocDialog(database).setVisible(true);
      }
    };
  }

  public String getGroupName() {
    return OrbadaDataMovePlugin.pluginGroupName;
  }

}

package pl.mpak.orbada.datamove.services;

import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import pl.mpak.orbada.datamove.OrbadaDataMovePlugin;
import pl.mpak.orbada.datamove.schema.ErDiagramDialog;
import pl.mpak.orbada.universal.providers.UniversalActionProvider;
import pl.mpak.usedb.core.Database;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/**
 * ORBADA (I3): "Diagram ER..." w menu Zapytanie edytora SQL - diagram tabel i kluczy obcych wybranego schematu
 * (ErDiagramDialog).
 */
public class ErDiagramProvider extends UniversalActionProvider {

  private static final long serialVersionUID = 1L;

  private final static StringManager stringManager = StringManagerFactory.getStringManager(OrbadaDataMovePlugin.class);

  public ErDiagramProvider() {
    setText(stringManager.getString("ErDiagramProvider-text"));
    setSmallIcon(pl.mpak.sky.gui.swing.ImageManager.getImage("/pl/mpak/res/icons/add_table16.gif"));
    setActionCommandKey("ErDiagramProvider");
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
    return stringManager.getString("ErDiagramProvider-description");
  }

  private ActionListener createActionListener() {
    return new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        if (accessibilities == null) {
          return;
        }
        Database database = accessibilities.getViewAccesibilities().getDatabase();
        new ErDiagramDialog(database).setVisible(true);
      }
    };
  }

  public String getGroupName() {
    return OrbadaDataMovePlugin.pluginGroupName;
  }

}

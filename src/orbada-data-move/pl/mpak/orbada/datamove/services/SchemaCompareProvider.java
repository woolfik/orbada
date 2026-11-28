package pl.mpak.orbada.datamove.services;

import java.awt.Component;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import javax.swing.SwingUtilities;
import pl.mpak.orbada.datamove.OrbadaDataMovePlugin;
import pl.mpak.orbada.datamove.schema.SchemaCompareDialog;
import pl.mpak.orbada.universal.gui.SqlQueryPanelView;
import pl.mpak.orbada.universal.providers.UniversalActionProvider;
import pl.mpak.sky.gui.swing.syntax.SyntaxEditor;
import pl.mpak.usedb.core.Database;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/**
 * ORBADA (I1): "Porownaj schematy..." w menu Zapytanie edytora SQL - schemat wzorcowy (w Oracle takze przez dblink)
 * porownany z biezacym, lista roznic i skrypt synchronizacji (SchemaCompareDialog).
 */
public class SchemaCompareProvider extends UniversalActionProvider {

  private static final long serialVersionUID = 1L;

  private final static StringManager stringManager = StringManagerFactory.getStringManager(OrbadaDataMovePlugin.class);

  public SchemaCompareProvider() {
    setText(stringManager.getString("SchemaCompareProvider-text"));
    setSmallIcon(pl.mpak.sky.gui.swing.ImageManager.getImage("/pl/mpak/res/icons/diff.gif"));
    setActionCommandKey("SchemaCompareProvider");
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
    return stringManager.getString("SchemaCompareProvider-description");
  }

  private ActionListener createActionListener() {
    return new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        if (accessibilities == null) {
          return;
        }
        final SyntaxEditor editor = accessibilities.getSyntaxEditor();
        Database database = accessibilities.getViewAccesibilities().getDatabase();
        new SchemaCompareDialog(database, new SchemaCompareDialog.Target() {
          public void open(String script) {
            Component panel = editor == null ? null : SwingUtilities.getAncestorOfClass(SqlQueryPanelView.class, editor);
            if (panel instanceof SqlQueryPanelView) {
              ((SqlQueryPanelView) panel).openText(script);
            } else if (editor != null) {
              editor.replaceSelection(script);
            }
          }
        }).setVisible(true);
      }
    };
  }

  public String getGroupName() {
    return OrbadaDataMovePlugin.pluginGroupName;
  }

}

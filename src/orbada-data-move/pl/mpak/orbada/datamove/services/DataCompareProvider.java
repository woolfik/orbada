package pl.mpak.orbada.datamove.services;

import java.awt.Component;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import pl.mpak.orbada.datamove.OrbadaDataMovePlugin;
import pl.mpak.orbada.datamove.compare.DataCompare;
import pl.mpak.orbada.datamove.compare.DataCompareDialog;
import pl.mpak.orbada.universal.gui.SqlQueryPanelView;
import pl.mpak.orbada.universal.providers.IUniversalViewAccessibilities;
import pl.mpak.orbada.universal.providers.UniversalActionProvider;
import pl.mpak.sky.gui.mr.ModalResult;
import pl.mpak.sky.gui.swing.MessageBox;
import pl.mpak.sky.gui.swing.syntax.SyntaxEditor;
import pl.mpak.usedb.core.Database;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/**
 * ORBADA (I2): "Porownaj dane..." w edytorze SQL (menu Zapytanie i menu pod prawym przyciskiem) - wynik zapytania
 * pod kursorem porownany z tabela docelowa, lista roznic i skrypt wyrownujacy (DataCompareDialog).
 */
public class DataCompareProvider extends UniversalActionProvider {

  private static final long serialVersionUID = 1L;

  private final static StringManager stringManager = StringManagerFactory.getStringManager(OrbadaDataMovePlugin.class);

  private boolean inPopup;

  public DataCompareProvider() {
    setText(stringManager.getString("DataCompareProvider-text"));
    setSmallIcon(pl.mpak.sky.gui.swing.ImageManager.getImage("/pl/mpak/res/icons/diff.gif"));
    setActionCommandKey("DataCompareProvider");
    addActionListener(createActionListener());
  }

  public boolean isForDatabase(Database database) {
    return database != null;
  }

  @Override
  public void setUniversalViewAccessibilities(IUniversalViewAccessibilities accessibilities) {
    super.setUniversalViewAccessibilities(accessibilities);
    // dodatkowo w menu pod prawym przyciskiem edytora (jedna instancja dostawcy na edytor)
    SyntaxEditor editor = accessibilities.getSyntaxEditor();
    if (!inPopup && editor != null && editor.getComponentPopupMenu() != null) {
      JPopupMenu popup = editor.getComponentPopupMenu();
      popup.addSeparator();
      popup.add(this);
      inPopup = true;
    }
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
    return stringManager.getString("DataCompareProvider-description");
  }

  private ActionListener createActionListener() {
    return new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        if (accessibilities == null) {
          return;
        }
        final SyntaxEditor editor = accessibilities.getSyntaxEditor();
        String sql = editor == null ? null : editor.getCurrentText();
        // zrodlo jest wykonywane - tylko SELECT / WITH, nigdy polecenie zmieniajace dane
        if (!DataCompare.isQuery(sql)) {
          MessageBox.show(editor, getText(), stringManager.getString("DataCompareProvider-no-query"), ModalResult.OK, MessageBox.INFORMATION);
          return;
        }
        Database database = accessibilities.getViewAccesibilities().getDatabase();
        new DataCompareDialog(database, sql, new DataCompareDialog.Target() {
          public void open(String script) {
            Component panel = SwingUtilities.getAncestorOfClass(SqlQueryPanelView.class, editor);
            if (panel instanceof SqlQueryPanelView) {
              ((SqlQueryPanelView) panel).openText(script);
            } else {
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

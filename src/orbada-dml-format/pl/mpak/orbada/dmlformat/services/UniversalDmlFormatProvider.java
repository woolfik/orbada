package pl.mpak.orbada.dmlformat.services;

import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.KeyEvent;

import javax.swing.ImageIcon;

import pl.mpak.orbada.dmlformat.Messages;
import pl.mpak.orbada.dmlformat.OrbadaDmlFormatPlugin;
import pl.mpak.orbada.dmlformat.SqlFormatSettings;
import pl.mpak.orbada.universal.providers.UniversalActionProvider;
import pl.mpak.orbada.util.sql.SqlFormatter;
import pl.mpak.sky.gui.swing.syntax.SyntaxEditor;
import pl.mpak.usedb.core.Database;

/**
 * Formatowanie SQL w edytorze (Ctrl+B): zaznaczenie albo polecenie pod kursorem.
 * <p>ORBADA (I5): zamiast podmian tekstu (lamanie przed FROM/WHERE, wszystko wielkimi literami) pelny formater
 * SQL i PL/SQL - pl.mpak.orbada.util.sql.SqlFormatter, ustawienia w SqlFormatSettings.
 *
 * @author akaluza
 */
public class UniversalDmlFormatProvider extends UniversalActionProvider {
  private static final long serialVersionUID = 1L;

  public UniversalDmlFormatProvider() {
    super();
    setShortCut(KeyEvent.VK_B, KeyEvent.CTRL_MASK);
    setText(Messages.getString("UniversalDmlFormatProvider.text")); //$NON-NLS-1$
    setSmallIcon(new ImageIcon(getClass().getResource("/pl/mpak/orbada/dmlformat/dmlformat.gif"))); //$NON-NLS-1$
    setActionCommandKey("UniversalDmlFormatProvider"); //$NON-NLS-1$
    addActionListener(createActionListener());
  }

  public boolean isForDatabase(Database database) {
    return database != null;
  }

  public boolean addToolButton() {
    return true;
  }

  public boolean addMenuItem() {
    return true;
  }

  public boolean addToEditor() {
    return true;
  }

  public String getDescription() {
    return Messages.getString("UniversalDmlFormatProvider.description"); //$NON-NLS-1$
  }

  private ActionListener createActionListener() {
    return new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        SyntaxEditor editor = accessibilities == null ? null : accessibilities.getSyntaxEditor();
        if (editor == null) {
          return;
        }
        String text = editor.getCurrentText();
        if (text == null || text.trim().length() == 0) {
          return;
        }
        String formatted = SqlFormatter.format(text, SqlFormatSettings.options(application));
        if (!formatted.equals(text)) {
          editor.replaceCurrentText(formatted);
        }
      }
    };
  }

  public String getGroupName() {
    return OrbadaDmlFormatPlugin.pluginGroupName;
  }

}

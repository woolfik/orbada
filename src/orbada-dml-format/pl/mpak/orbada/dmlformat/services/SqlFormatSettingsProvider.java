package pl.mpak.orbada.dmlformat.services;

import java.awt.Component;
import javax.swing.Icon;
import pl.mpak.orbada.dmlformat.Messages;
import pl.mpak.orbada.dmlformat.OrbadaDmlFormatPlugin;
import pl.mpak.orbada.dmlformat.gui.SqlFormatSettingsPanel;
import pl.mpak.orbada.plugins.providers.SettingsProvider;
import pl.mpak.orbada.universal.OrbadaUniversalPlugin;

/**
 * ORBADA (I5): ustawienia formatera SQL.
 */
public class SqlFormatSettingsProvider extends SettingsProvider {

  @Override
  public String getSettingsPath() {
    return OrbadaUniversalPlugin.universalGroupName + Messages.getString("SqlFormatSettingsProvider.settings-path");
  }

  @Override
  public Icon getIcon() {
    return null;
  }

  @Override
  public Component getSettingsComponent() {
    return new SqlFormatSettingsPanel(application);
  }

  public String getDescription() {
    return Messages.getString("SqlFormatSettingsProvider.description");
  }

  public String getGroupName() {
    return OrbadaDmlFormatPlugin.pluginGroupName;
  }

}

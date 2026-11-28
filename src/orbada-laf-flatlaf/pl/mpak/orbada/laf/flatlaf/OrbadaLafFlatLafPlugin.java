package pl.mpak.orbada.laf.flatlaf;

import java.util.ArrayList;
import java.util.List;
import pl.mpak.orbada.Consts;
import pl.mpak.orbada.laf.flatlaf.services.FlatLafLightLookAndFeelService;
import pl.mpak.orbada.laf.flatlaf.services.FlatLafDarkLookAndFeelService;
import pl.mpak.orbada.laf.flatlaf.services.FlatLafIntelliJLookAndFeelService;
import pl.mpak.orbada.laf.flatlaf.services.FlatLafDarculaLookAndFeelService;
import pl.mpak.orbada.plugins.OrbadaPlugin;
import pl.mpak.orbada.plugins.queue.PluginMessage;
import pl.mpak.plugins.spi.IPlugin;
import pl.mpak.plugins.spi.IPluginProvider;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;
import pl.mpak.util.id.VersionID;

/**
 * Wyglad FlatLaf (I7): jasny i ciemny, nowoczesny Look And Feel (FlatLaf Light, Dark, IntelliJ, Darcula).
 * Przy ciemnym wygladzie edytor i siatki danych dostaja ciemne kolory (pl.mpak.sky.gui.swing.DarkTheme).
 */
public class OrbadaLafFlatLafPlugin extends OrbadaPlugin {

  private StringManager i18n = StringManagerFactory.getStringManager(OrbadaLafFlatLafPlugin.class);

  public final static String pluginName = "FlatLaf";
  public final static ArrayList<Class<? extends IPluginProvider>> classList = new ArrayList<Class<? extends IPluginProvider>>();

  @Override
  public String getInternalName() {
    return "OrbadaLafFlatLafPlugin";
  }

  @Override
  public String getDescriptiveName() {
    return String.format(i18n.getString("OrbadaLafFlatLafPlugin-descriptive-name"), new Object[] {getVersion()});
  }

  @Override
  public String getDescription() {
    return i18n.getString("OrbadaLafFlatLafPlugin-description");
  }

  @Override
  public String getCategory() {
    return "IDE,LAF";
  }

  @Override
  public String getAuthor() {
    return "ORBADA";
  }

  @Override
  public String getCopyrights() {
    return "FlatLaf (c) FormDev Software GmbH, Apache License 2.0";
  }

  @Override
  public String getWebSite() {
    return "https://www.formdev.com/flatlaf/";
  }

  @Override
  public String getUpdateSite() {
    return null;
  }

  @Override
  public String getVersion() {
    return new VersionID(1, 0, 0, 1).toString();
  }

  @Override
  public String getLicence() {
    return null;
  }

  @Override
  public String getUniqueID() {
    return Consts.orbadaLafFlatLafPluginId;
  }

  @Override
  public void load() {
  }

  @Override
  public void unload() {
  }

  @Override
  public void initialize() {
    classList.clear();
    classList.add(FlatLafLightLookAndFeelService.class);
    classList.add(FlatLafDarkLookAndFeelService.class);
    classList.add(FlatLafIntelliJLookAndFeelService.class);
    classList.add(FlatLafDarculaLookAndFeelService.class);
  }

  @Override
  public boolean requires(List<IPlugin> loadedPlugins) {
    return true;
  }

  @Override
  public Class<IPluginProvider>[] getProviderArray() {
    return classList.toArray(new Class[classList.size()]);
  }

  @Override
  public void processMessage(PluginMessage message) {
  }

}

package pl.mpak.orbada.laf.flatlaf.services;

import pl.mpak.orbada.Consts;
import pl.mpak.orbada.laf.flatlaf.starters.FlatLafIntelliJLookAndFeelStarter;
import pl.mpak.orbada.plugins.providers.ILookAndFeelStarter;
import pl.mpak.orbada.plugins.providers.LookAndFeelProvider;

public class FlatLafIntelliJLookAndFeelService extends LookAndFeelProvider {

  public final static String lookAndFeelId = "flatlaf-intellij-look-and-feel-service";

  @Override
  public String getLookAndFeelId() {
    return lookAndFeelId;
  }

  @Override
  public Class<? extends ILookAndFeelStarter> getLookAndFeelClass() {
    return FlatLafIntelliJLookAndFeelStarter.class;
  }

  @Override
  public String getDescription() {
    return "FlatLaf IntelliJ";
  }

  @Override
  public String getGroupName() {
    return Consts.orbadaLookAndFeelGroupName;
  }

}

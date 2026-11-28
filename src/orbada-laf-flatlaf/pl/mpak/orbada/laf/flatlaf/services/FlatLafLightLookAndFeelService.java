package pl.mpak.orbada.laf.flatlaf.services;

import pl.mpak.orbada.Consts;
import pl.mpak.orbada.laf.flatlaf.starters.FlatLafLightLookAndFeelStarter;
import pl.mpak.orbada.plugins.providers.ILookAndFeelStarter;
import pl.mpak.orbada.plugins.providers.LookAndFeelProvider;

public class FlatLafLightLookAndFeelService extends LookAndFeelProvider {

  public final static String lookAndFeelId = "flatlaf-light-look-and-feel-service";

  @Override
  public String getLookAndFeelId() {
    return lookAndFeelId;
  }

  @Override
  public Class<? extends ILookAndFeelStarter> getLookAndFeelClass() {
    return FlatLafLightLookAndFeelStarter.class;
  }

  @Override
  public String getDescription() {
    return "FlatLaf Light";
  }

  @Override
  public String getGroupName() {
    return Consts.orbadaLookAndFeelGroupName;
  }

}

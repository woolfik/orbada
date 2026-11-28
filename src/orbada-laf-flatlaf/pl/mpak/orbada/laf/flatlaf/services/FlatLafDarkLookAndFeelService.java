package pl.mpak.orbada.laf.flatlaf.services;

import pl.mpak.orbada.Consts;
import pl.mpak.orbada.laf.flatlaf.starters.FlatLafDarkLookAndFeelStarter;
import pl.mpak.orbada.plugins.providers.ILookAndFeelStarter;
import pl.mpak.orbada.plugins.providers.LookAndFeelProvider;

public class FlatLafDarkLookAndFeelService extends LookAndFeelProvider {

  public final static String lookAndFeelId = "flatlaf-dark-look-and-feel-service";

  @Override
  public String getLookAndFeelId() {
    return lookAndFeelId;
  }

  @Override
  public Class<? extends ILookAndFeelStarter> getLookAndFeelClass() {
    return FlatLafDarkLookAndFeelStarter.class;
  }

  @Override
  public String getDescription() {
    return "FlatLaf Dark";
  }

  @Override
  public String getGroupName() {
    return Consts.orbadaLookAndFeelGroupName;
  }

}

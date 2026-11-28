package pl.mpak.orbada.laf.flatlaf.services;

import pl.mpak.orbada.Consts;
import pl.mpak.orbada.laf.flatlaf.starters.FlatLafDarculaLookAndFeelStarter;
import pl.mpak.orbada.plugins.providers.ILookAndFeelStarter;
import pl.mpak.orbada.plugins.providers.LookAndFeelProvider;

public class FlatLafDarculaLookAndFeelService extends LookAndFeelProvider {

  public final static String lookAndFeelId = "flatlaf-darcula-look-and-feel-service";

  @Override
  public String getLookAndFeelId() {
    return lookAndFeelId;
  }

  @Override
  public Class<? extends ILookAndFeelStarter> getLookAndFeelClass() {
    return FlatLafDarculaLookAndFeelStarter.class;
  }

  @Override
  public String getDescription() {
    return "FlatLaf Darcula";
  }

  @Override
  public String getGroupName() {
    return Consts.orbadaLookAndFeelGroupName;
  }

}

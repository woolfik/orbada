package pl.mpak.orbada.laf.flatlaf.starters;

import javax.swing.UnsupportedLookAndFeelException;

public class FlatLafIntelliJLookAndFeelStarter extends FlatLafLookAndFeelStarter {

  @Override
  public void start() throws UnsupportedLookAndFeelException, ClassNotFoundException, InstantiationException, IllegalAccessException {
    start("com.formdev.flatlaf.FlatIntelliJLaf");
  }

}

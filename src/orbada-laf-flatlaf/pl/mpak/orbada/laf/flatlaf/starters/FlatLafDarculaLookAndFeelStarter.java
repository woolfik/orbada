package pl.mpak.orbada.laf.flatlaf.starters;

import javax.swing.UnsupportedLookAndFeelException;

public class FlatLafDarculaLookAndFeelStarter extends FlatLafLookAndFeelStarter {

  @Override
  public void start() throws UnsupportedLookAndFeelException, ClassNotFoundException, InstantiationException, IllegalAccessException {
    start("com.formdev.flatlaf.FlatDarculaLaf");
  }

}

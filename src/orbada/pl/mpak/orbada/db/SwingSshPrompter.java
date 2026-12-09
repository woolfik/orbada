package pl.mpak.orbada.db;

import java.util.concurrent.Callable;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import javax.swing.event.AncestorEvent;
import javax.swing.event.AncestorListener;
import pl.mpak.orbada.util.SshTunnel;
import pl.mpak.sky.gui.mr.ModalResult;
import pl.mpak.sky.gui.swing.MessageBox;
import pl.mpak.sky.gui.swing.SwingUtil;

/**
 * I26: pytania tunelu SSH w oknach Orbady (nowy klucz serwera, haslo, haslo klucza). Wolane z watku laczenia -
 * okna pokazywane w watku Swing (SwingUtil.invokeAndWait).
 */
public class SwingSshPrompter implements SshTunnel.Prompter {

  /** Znane klucze serwerow SSH (I26) - w profilu Orbady, osobno od ~/.ssh/known_hosts */
  public static java.io.File knownHostsFile() {
    return new java.io.File(pl.mpak.orbada.core.Application.get().getConfigPath(), "ssh_known_hosts");
  }

  @Override
  public boolean confirm(String title, String message) {
    return MessageBox.show(null, title, message, ModalResult.YESNO, MessageBox.QUESTION) == ModalResult.YES;
  }

  @Override
  public String secret(final String title, final String message) {
    return SwingUtil.invokeAndWait(new Callable<String>() {
      @Override
      public String call() throws Exception {
        final JPasswordField field = new JPasswordField(24);
        field.addAncestorListener(new AncestorListener() {
          @Override
          public void ancestorAdded(AncestorEvent event) {
            field.requestFocusInWindow();
          }
          @Override
          public void ancestorRemoved(AncestorEvent event) {
          }
          @Override
          public void ancestorMoved(AncestorEvent event) {
          }
        });
        int r = JOptionPane.showConfirmDialog(null, new Object[] {new JLabel(message), field}, title,
          JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
        return r == JOptionPane.OK_OPTION ? new String(field.getPassword()) : null;
      }
    });
  }
}

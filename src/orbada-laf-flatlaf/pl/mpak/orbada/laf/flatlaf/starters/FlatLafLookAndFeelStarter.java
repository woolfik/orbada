package pl.mpak.orbada.laf.flatlaf.starters;

import java.awt.EventQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import javax.swing.LookAndFeel;
import javax.swing.UIManager;
import javax.swing.UnsupportedLookAndFeelException;
import pl.mpak.orbada.plugins.IApplication;
import pl.mpak.orbada.plugins.providers.ILookAndFeelStarter;

/**
 * Uruchomienie wygladu FlatLaf (I7). Klasa wygladu ladowana tym samym class loaderem co wtyczka - biblioteka
 * lib/laf/flatlaf.jar jest na sciezce startup.jar razem z wtyczkami. Blad ustawienia wygladu przekazywany jest
 * dalej (Application.start loguje go i zostawia wyglad domyslny).
 */
public abstract class FlatLafLookAndFeelStarter implements ILookAndFeelStarter {

  protected IApplication application;

  @Override
  public void setApplication(IApplication application) {
    this.application = application;
  }

  protected void start(String className) throws UnsupportedLookAndFeelException, ClassNotFoundException {
    final Class<?> clazz = getClass().getClassLoader().loadClass(className);
    FutureTask<Object> task = new FutureTask<Object>(new Runnable() {
      @Override
      public void run() {
        try {
          UIManager.setLookAndFeel((LookAndFeel) clazz.getDeclaredConstructor().newInstance());
        }
        catch (RuntimeException ex) {
          throw ex;
        }
        catch (Exception ex) {
          throw new IllegalStateException(ex);
        }
      }
    }, null);
    try {
      if (EventQueue.isDispatchThread()) {
        task.run();
      }
      else {
        EventQueue.invokeAndWait(task);
      }
      task.get();
    }
    catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw unsupported(className, ex);
    }
    catch (ExecutionException ex) {
      throw unsupported(className, ex.getCause());
    }
    catch (java.lang.reflect.InvocationTargetException ex) {
      throw unsupported(className, ex.getCause());
    }
  }

  private static UnsupportedLookAndFeelException unsupported(String className, Throwable cause) {
    Throwable c = cause instanceof IllegalStateException && cause.getCause() != null ? cause.getCause() : cause;
    UnsupportedLookAndFeelException ex = new UnsupportedLookAndFeelException(className + ": " + c);
    ex.initCause(c);
    return ex;
  }

}

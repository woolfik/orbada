package pl.mpak.orbada.export;

import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import pl.mpak.orbada.plugins.ISettings;
import pl.mpak.sky.gui.mr.ModalResult;
import pl.mpak.sky.gui.swing.MessageBox;
import pl.mpak.sky.gui.swing.SwingUtil;
import pl.mpak.util.ExceptionUtil;
import pl.mpak.util.FileUtil;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;
import pl.mpak.util.files.FileExtensionFilter;
import pl.mpak.util.variant.Variant;

/** Zapis tekstu eksportu: do schowka albo do pliku UTF-8 wybranego przez uzytkownika. */
final class ExportTextOutput {

  private static final StringManager stringManager = StringManagerFactory.getStringManager(OrbadaExportPlugin.class);

  private ExportTextOutput() {
  }

  static void write(String text, ISettings config, String extension, String filterName) {
    if (config.getValue("to-clipboard", false)) {
      Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
      return;
    }
    File last = null;
    String lastName = config.getValue("file-name", "");
    if (lastName.length() > 0) {
      last = new File(lastName);
    }
    File file = FileUtil.selectFileToSave(SwingUtil.getRootFrame(), null, null, last,
      new FileExtensionFilter[] {new FileExtensionFilter(filterName, new String[] {"." + extension})});
    if (file == null) {
      return;
    }
    if (file.getName().indexOf('.') < 0) {
      file = new File(file.getPath() + "." + extension);
    }
    config.setValue("file-name", new Variant(file.getAbsolutePath()));
    config.store();
    try {
      Writer out = new OutputStreamWriter(new FileOutputStream(file), "UTF-8");
      try {
        out.write(text);
      } finally {
        out.close();
      }
    } catch (Exception ex) {
      ExceptionUtil.processException(ex);
      MessageBox.show(SwingUtil.getRootFrame(), stringManager.getString("error"), ex.getMessage(), ModalResult.OK, MessageBox.ERROR);
    }
  }

}

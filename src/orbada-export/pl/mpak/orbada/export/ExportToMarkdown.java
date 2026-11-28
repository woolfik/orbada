package pl.mpak.orbada.export;

import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import javax.swing.JTable;
import pl.mpak.orbada.plugins.ISettings;
import pl.mpak.orbada.plugins.providers.ExportTableActionProvider;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/** Eksport wyniku do tabeli Markdown - plik albo schowek (I29). */
public class ExportToMarkdown extends ExportTableActionProvider {

  private final StringManager stringManager = StringManagerFactory.getStringManager(OrbadaExportPlugin.class);

  public ExportToMarkdown() {
    setText(stringManager.getString("ExportToMarkdown-text"));
    setActionCommandKey("ExportToMarkdown");
    addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent event) {
        JTable table = getTable(event);
        if (table != null && ExportTextDialog.showDialog(getConfig(), true)) {
          StringBuilder sb = new StringBuilder();
          try {
            ExportTextFormat.writeMarkdown(sb, new JTableRows(table), getConfig().getValue("null-text", ""));
          } catch (java.io.IOException ex) {
            // StringBuilder nie rzuca IOException
          }
          ExportTextOutput.write(sb.toString(), getConfig(), "md", stringManager.getString("ExportToMarkdown-files"));
        }
      }
    });
  }

  public String getDescription() {
    return stringManager.getString("ExportToMarkdown-description");
  }

  private ISettings getConfig() {
    return application.getSettings("export-to-markdown");
  }

  public String getGroupName() {
    return OrbadaExportPlugin.exportGroupName;
  }

}

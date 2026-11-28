package pl.mpak.orbada.export;

import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import javax.swing.JTable;
import pl.mpak.orbada.plugins.ISettings;
import pl.mpak.orbada.plugins.providers.ExportTableActionProvider;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/** Eksport wyniku do JSON - plik albo schowek (I29). */
public class ExportToJson extends ExportTableActionProvider {

  private final StringManager stringManager = StringManagerFactory.getStringManager(OrbadaExportPlugin.class);

  public ExportToJson() {
    setText(stringManager.getString("ExportToJson-text"));
    setActionCommandKey("ExportToJson");
    addActionListener(new ActionListener() {
      public void actionPerformed(ActionEvent event) {
        JTable table = getTable(event);
        if (table != null && ExportTextDialog.showDialog(getConfig(), false)) {
          StringBuilder sb = new StringBuilder();
          try {
            ExportTextFormat.writeJson(sb, new JTableRows(table), getConfig().getValue("pretty", false));
          } catch (java.io.IOException ex) {
            // StringBuilder nie rzuca IOException
          }
          ExportTextOutput.write(sb.toString(), getConfig(), "json", stringManager.getString("ExportToJson-files"));
        }
      }
    });
  }

  public String getDescription() {
    return stringManager.getString("ExportToJson-description");
  }

  private ISettings getConfig() {
    return application.getSettings("export-to-json");
  }

  public String getGroupName() {
    return OrbadaExportPlugin.exportGroupName;
  }

}

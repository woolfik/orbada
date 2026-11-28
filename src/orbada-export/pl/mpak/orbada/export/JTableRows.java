package pl.mpak.orbada.export;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import javax.swing.JTable;
import pl.mpak.orbada.Consts;
import pl.mpak.util.variant.Variant;

/** Dane JTable dla ExportTextFormat: kolumny i wiersze w kolejnosci widoku. */
class JTableRows implements ExportTextFormat.Rows {

  private final JTable table;
  private final Variant variant;

  JTableRows(JTable table) {
    this.table = table;
    DecimalFormatSymbols dfs = new DecimalFormatSymbols();
    dfs.setDecimalSeparator(Consts.defaultSomeDataExportDecimalSeparator.charAt(0));
    this.variant = new Variant(new DecimalFormat(Consts.defaultDataExportDecimalFormat, dfs));
  }

  public int getRowCount() {
    return table.getRowCount();
  }

  public int getColumnCount() {
    return table.getColumnCount();
  }

  public String getColumnName(int column) {
    Object header = table.getColumnModel().getColumn(column).getHeaderValue();
    return header == null ? null : header.toString().trim();
  }

  public Object getValue(int row, int column) {
    Object value = table.getValueAt(row, column);
    try {
      variant.setValue(value);
      if (variant.isNullValue()) {
        return null;
      }
      Object raw = variant.getValue();
      if (raw instanceof Number || raw instanceof Boolean) {
        return raw;
      }
      return variant.toString();
    } catch (Exception ex) {
      return value == null ? null : value.toString();
    }
  }

}

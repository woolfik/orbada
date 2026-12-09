package pl.mpak.orbada.imports.csv.engine;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.CellValue;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import pl.mpak.util.variant.Variant;

/**
 * RowSource z arkusza Excela (.xls, .xlsx) - I29. Arkusz wczytywany w calosci do pamieci,
 * wartosci komorek zamieniane na tekst tak, jak wygladalyby w pliku CSV:
 * liczby z kropka dziesietna bez notacji wykladniczej, daty w formacie, ktory import rozpoznaje jako date,
 * formuly - zapamietany wynik.
 */
public class ExcelRowSource implements RowSource {

  private final List<String[]> rows;
  private final int columnCount;
  private int position = -1;
  private int dataStart;
  private String[] headers;
  private Map<String, Integer> headerIndex;

  /**
   * @param sheetName nazwa arkusza; null lub pusta - pierwszy arkusz
   */
  public ExcelRowSource(File file, String sheetName, boolean trimWhitespace, boolean skipEmptyRows) throws IOException {
    Workbook wb = open(file);
    try {
      rows = new ArrayList<String[]>();
      columnCount = read(wb, sheetName, trimWhitespace, skipEmptyRows, rows);
    } finally {
      wb.close();
    }
  }

  /** Wiersze arkusza do listy; wynik - liczba kolumn */
  private static int read(Workbook wb, String sheetName, boolean trimWhitespace, boolean skipEmptyRows,
                          List<String[]> rows) throws IOException {
    Sheet sheet = null;
    if (sheetName != null && sheetName.length() > 0) {
      sheet = wb.getSheet(sheetName);
      if (sheet == null) {
        throw new IOException("Sheet not found: " + sheetName);
      }
    }
    else if (wb.getNumberOfSheets() > 0) {
      sheet = wb.getSheetAt(0);
    }
    int max = 0;
    FormulaEvaluator evaluator = wb.getCreationHelper().createFormulaEvaluator();
    if (sheet != null) {
      for (int r = sheet.getFirstRowNum(); r <= sheet.getLastRowNum(); r++) {
        Row row = sheet.getRow(r);
        int last = row == null ? 0 : Math.max(0, row.getLastCellNum());
        String[] values = new String[last];
        boolean empty = true;
        for (int c = 0; c < last; c++) {
          values[c] = cellText(row.getCell(c), evaluator, trimWhitespace);
          if (values[c].length() > 0) {
            empty = false;
          }
        }
        if (empty) {
          if (skipEmptyRows) {
            continue;
          }
          values = new String[0];
        }
        else {
          values = trimTrailingEmpty(values);
        }
        max = Math.max(max, values.length);
        rows.add(values);
      }
    }
    for (int i = 0; i < rows.size(); i++) {
      rows.set(i, pad(rows.get(i), max));
    }
    return max;
  }

  /** Czy plik jest arkuszem Excela (po rozszerzeniu). */
  public static boolean isExcelFile(String fileName) {
    if (fileName == null) {
      return false;
    }
    String n = fileName.toLowerCase(Locale.ROOT);
    return n.endsWith(".xls") || n.endsWith(".xlsx") || n.endsWith(".xlsm");
  }

  /** Nazwy arkuszy skoroszytu. */
  public static String[] sheetNames(File file) throws IOException {
    Workbook wb = open(file);
    try {
      String[] names = new String[wb.getNumberOfSheets()];
      for (int i = 0; i < names.length; i++) {
        names[i] = wb.getSheetName(i);
      }
      return names;
    } finally {
      wb.close();
    }
  }

  private static Workbook open(File file) throws IOException {
    InputStream in = new FileInputStream(file);
    try {
      return WorkbookFactory.create(in);
    } catch (IOException ex) {
      throw ex;
    } catch (Exception ex) {
      throw new IOException(ex.getMessage(), ex);
    } finally {
      in.close();
    }
  }

  private static String[] trimTrailingEmpty(String[] values) {
    int n = values.length;
    while (n > 0 && values[n - 1].length() == 0) {
      n--;
    }
    if (n == values.length) {
      return values;
    }
    String[] result = new String[n];
    System.arraycopy(values, 0, result, 0, n);
    return result;
  }

  private static String[] pad(String[] values, int length) {
    if (values.length == length) {
      return values;
    }
    String[] result = new String[length];
    for (int i = 0; i < length; i++) {
      result[i] = i < values.length ? values[i] : "";
    }
    return result;
  }

  /**
   * Tekst komorki. Formuly przeliczane evaluatorem (aktualna wartosc); gdy sie nie da
   * (np. odwolanie do innego pliku, nieobslugiwana funkcja) - zapamietany w pliku wynik.
   */
  static String cellText(Cell cell, FormulaEvaluator evaluator, boolean trim) {
    if (cell == null) {
      return "";
    }
    CellType type = cell.getCellType();
    if (type == CellType.FORMULA) {
      CellValue value = null;
      if (evaluator != null) {
        try {
          value = evaluator.evaluate(cell);
        } catch (RuntimeException ex) {
          value = null;
        }
      }
      if (value != null) {
        switch (value.getCellType()) {
          case NUMERIC:
            if (DateUtil.isCellDateFormatted(cell)) {
              return dateText(DateUtil.getJavaDate(value.getNumberValue()));
            }
            return numberText(value.getNumberValue());
          case STRING:
            return text(value.getStringValue(), trim);
          case BOOLEAN:
            return value.getBooleanValue() ? "true" : "false";
          default:
            return "";
        }
      }
      type = cell.getCachedFormulaResultType();
    }
    switch (type) {
      case NUMERIC:
        if (DateUtil.isCellDateFormatted(cell)) {
          return dateText(cell.getDateCellValue());
        }
        return numberText(cell.getNumericCellValue());
      case STRING:
        return text(cell.getRichStringCellValue().getString(), trim);
      case BOOLEAN:
        return cell.getBooleanCellValue() ? "true" : "false";
      default:
        return "";
    }
  }

  private static String text(String s, boolean trim) {
    return s == null ? "" : (trim ? s.trim() : s);
  }

  /** Liczba z kropka, bez wykladnika; calkowite bez ".0". */
  static String numberText(double d) {
    if (Double.isNaN(d) || Double.isInfinite(d)) {
      return "";
    }
    if (d == Math.rint(d) && Math.abs(d) < 1e15) {
      return Long.toString((long) d);
    }
    BigDecimal bd = BigDecimal.valueOf(d).stripTrailingZeros();
    return bd.scale() < 0 ? bd.setScale(0).toPlainString() : bd.toPlainString();
  }

  /** Data jak w CSV: format ustawiony w Orbadzie, a gdy go brak - domyslny format daty / daty i czasu. */
  static String dateText(Date date) {
    if (date == null) {
      return "";
    }
    Calendar cal = Calendar.getInstance();
    cal.setTime(date);
    boolean time = cal.get(Calendar.HOUR_OF_DAY) != 0 || cal.get(Calendar.MINUTE) != 0
      || cal.get(Calendar.SECOND) != 0 || cal.get(Calendar.MILLISECOND) != 0;
    DateFormat format = time ? Variant.getTimeStampFormat() : Variant.getDateFormat();
    if (format == null) {
      format = time ? DateFormat.getDateTimeInstance() : DateFormat.getDateInstance();
    }
    return format.format(date);
  }

  public boolean readHeaders() {
    if (position + 1 >= rows.size()) {
      return false;
    }
    position++;
    String[] raw = rows.get(position);
    headers = new String[raw.length];
    headerIndex = new HashMap<String, Integer>();
    for (int i = 0; i < raw.length; i++) {
      String name = raw[i].trim().length() == 0 ? "COLUMN" + (i + 1) : raw[i].trim();
      String unique = name;
      for (int n = 2; headerIndex.containsKey(unique); n++) {
        unique = name + "_" + n;
      }
      headers[i] = unique;
      headerIndex.put(unique, i);
    }
    dataStart = position + 1;
    return true;
  }

  public String[] getHeaders() {
    return headers;
  }

  public boolean readRecord() {
    if (position + 1 >= rows.size()) {
      position = rows.size();
      return false;
    }
    position++;
    return true;
  }

  public String[] getValues() {
    return position >= 0 && position < rows.size() ? rows.get(position) : new String[0];
  }

  public String get(String headerName) {
    Integer i = headerIndex == null ? null : headerIndex.get(headerName);
    return i == null ? "" : get(i);
  }

  public String get(int columnIndex) {
    String[] v = getValues();
    return columnIndex >= 0 && columnIndex < v.length ? v[columnIndex] : "";
  }

  public long getCurrentRecord() {
    return position - dataStart;
  }

  public char getDelimiter() {
    return '\t';
  }

  public void close() {
  }

  /** Liczba kolumn arkusza (najdluzszy wiersz). */
  public int getColumnCount() {
    return columnCount;
  }

}

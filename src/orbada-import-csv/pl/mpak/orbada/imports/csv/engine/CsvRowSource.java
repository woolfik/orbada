package pl.mpak.orbada.imports.csv.engine;

import com.csvreader.CsvReader;
import java.io.IOException;

/** RowSource na CsvReader - dotychczasowe zachowanie importu CSV. */
class CsvRowSource implements RowSource {

  private final CsvReader csv;

  CsvRowSource(CsvReader csv) {
    this.csv = csv;
  }

  public boolean readHeaders() throws IOException {
    return csv.readHeaders();
  }

  public String[] getHeaders() throws IOException {
    return csv.getHeaders();
  }

  public boolean readRecord() throws IOException {
    return csv.readRecord();
  }

  public String[] getValues() throws IOException {
    return csv.getValues();
  }

  public String get(String headerName) throws IOException {
    return csv.get(headerName);
  }

  public String get(int columnIndex) throws IOException {
    return csv.get(columnIndex);
  }

  public long getCurrentRecord() {
    return csv.getCurrentRecord();
  }

  public char getDelimiter() {
    return csv.getDelimiter();
  }

  public void close() {
    csv.close();
  }

}

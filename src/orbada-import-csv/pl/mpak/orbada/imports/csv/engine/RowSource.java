package pl.mpak.orbada.imports.csv.engine;

import java.io.IOException;

/** Zrodlo wierszy importu: plik CSV albo arkusz Excela (I29). Odpowiednik uzywanej czesci CsvReader. */
public interface RowSource {

  boolean readHeaders() throws IOException;

  String[] getHeaders() throws IOException;

  boolean readRecord() throws IOException;

  String[] getValues() throws IOException;

  /** Wartosc kolumny o nazwie z naglowka; "" gdy brak. */
  String get(String headerName) throws IOException;

  /** Wartosc kolumny o indeksie; "" gdy poza zakresem. */
  String get(int columnIndex) throws IOException;

  /** Numer biezacego rekordu danych liczony od 0. */
  long getCurrentRecord();

  char getDelimiter();

  void close();

}

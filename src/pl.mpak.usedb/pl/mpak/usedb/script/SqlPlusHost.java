package pl.mpak.usedb.script;

import java.io.File;
import java.io.IOException;

/**
 * ORBADA (I27): otoczenie skryptu w trybie SQL*Plus (SQLScript.setSqlPlus) - pytania o wartosci, komunikaty, SPOOL.
 * Metody wolane z watku wykonujacego skrypt.
 */
public interface SqlPlusHost {

  /**
   * Wartosc zmiennej podstawienia (&amp;x) albo ACCEPT.
   * @return wartosc; null - przerwanie skryptu
   */
  String askValue(String name, String prompt, String defaultValue, boolean hide);

  /** PROMPT, DBMS_OUTPUT, informacje */
  void print(String text);

  /** Ostrzezenia i bledy (np. kompilacja PL/SQL z bledami, brak pliku) */
  void error(String text);

  /** SPOOL: zapis dalszego wyniku do pliku (file != null) albo koniec zapisu (file == null) */
  void spool(File file, boolean append) throws IOException;

}

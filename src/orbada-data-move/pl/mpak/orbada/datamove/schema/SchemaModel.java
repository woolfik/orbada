package pl.mpak.orbada.datamove.schema;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * ORBADA (I1): model schematu do porownania - tabele (kolumny, ograniczenia, indeksy), sekwencje,
 * widoki i kod. Nazwy dokladnie jak w slowniku bazy (dopasowanie po nazwie z rozroznieniem wielkosci liter).
 */
public class SchemaModel {

  /** Kolumna tabeli lub widoku */
  public static class Column {
    public String name;
    /** pelny typ, np. VARCHAR2(10 BYTE), NUMBER(12,2) */
    public String type;
    public boolean nullable = true;
    /** wyrazenie domyslne (bez spacji na koncach) albo null */
    public String defaultValue;
    /** wyrazenie kolumny wirtualnej (Oracle) albo null */
    public String virtual;
    /** identity (Oracle): "ALWAYS" / "BY DEFAULT" albo null */
    public String identity;
    /** komentarz (I22, dokumentacja; nie porownywany) albo null */
    public String comment;
  }

  public static final char PRIMARY = 'P';
  public static final char UNIQUE = 'U';
  public static final char FOREIGN = 'R';
  public static final char CHECK = 'C';

  /** Ograniczenie: P, U, R (klucz obcy), C (CHECK) */
  public static class Constraint {
    public String name;
    public char kind;
    /** nazwa nadana przez baze (SYS_C...) - przy tworzeniu pomijana */
    public boolean generatedName;
    public final List<String> columns = new ArrayList<String>();
    /** tabela wskazywana przez klucz obcy (z innym schematem: schemat.tabela) */
    public String refTable;
    /** schemat tabeli wskazywanej, gdy inny niz porownywany */
    public String refSchema;
    public final List<String> refColumns = new ArrayList<String>();
    /** CASCADE, SET NULL albo null (NO ACTION) */
    public String deleteRule;
    public String condition;

    /** Tresc ograniczenia bez nazwy - do dopasowania stron */
    public String signature() {
      StringBuilder sb = new StringBuilder().append(kind).append(columns);
      if (kind == FOREIGN) {
        sb.append("->").append(refSchema == null ? "" : refSchema + ".").append(refTable).append(refColumns)
          .append(" ON DELETE ").append(deleteRule == null ? "" : deleteRule);
      }
      if (kind == CHECK) {
        sb.append(SchemaCompare.normalizeSql(condition));
      }
      return sb.toString();
    }
  }

  /** Indeks (bez indeksow ograniczen PK/UK) */
  public static class Index {
    public String name;
    public boolean unique;
    public boolean bitmap;
    public boolean generatedName;
    /** kolumny albo wyrazenia, z " DESC" dla malejacych */
    public final List<String> columns = new ArrayList<String>();

    public String signature() {
      return (unique ? "U" : bitmap ? "B" : "N") + SchemaCompare.normalizeSql(columns.toString());
    }
  }

  public static class Table {
    public String name;
    /** komentarz (I22, dokumentacja; nie porownywany) albo null */
    public String comment;
    public final Map<String, Column> columns = new LinkedHashMap<String, Column>();
    public final List<Constraint> constraints = new ArrayList<Constraint>();
    public final List<Index> indexes = new ArrayList<Index>();
  }

  public static class Sequence {
    public String name;
    public BigDecimal minValue;
    public BigDecimal maxValue;
    public BigDecimal increment;
    public BigDecimal lastNumber;
    public long cache;
    public boolean cycle;
    public boolean order;

    /** Definicja bez biezacej wartosci */
    public String signature() {
      return increment + "/" + minValue + "/" + maxValue + "/" + cache + "/" + cycle + "/" + order;
    }
  }

  public static final String VIEW = "VIEW";

  /** Widok albo kod (PROCEDURE, FUNCTION, PACKAGE, PACKAGE BODY, TYPE, TYPE BODY, TRIGGER) */
  public static class Code {
    public String type;
    public String name;
    /** tekst (dla kodu Oracle od slowa typu, bez CREATE OR REPLACE; dla widoku zapytanie) albo null, gdy baza go nie podaje */
    public String text;
    /** kolumny widoku */
    public final List<String> columns = new ArrayList<String>();
    /** kolumny widoku z typem i komentarzem (I22, dokumentacja) */
    public final List<Column> columnInfo = new ArrayList<Column>();
    /** komentarz widoku (I22, dokumentacja) albo null */
    public String comment;
  }

  public static class Schema {
    public String name;
    public String dblink;
    public final Map<String, Table> tables = new TreeMap<String, Table>();
    public final Map<String, Sequence> sequences = new TreeMap<String, Sequence>();
    /** klucz: typ + "/" + nazwa */
    public final Map<String, Code> code = new TreeMap<String, Code>();
    /**
     * Rodzaje kodu niewidoczne w calosci (Oracle: cudzy schemat bez CREATE ANY PROCEDURE / CREATE ANY TRIGGER...) -
     * nie porownywane po zadnej stronie, zeby brak widocznosci nie wygladal jak brak obiektu
     */
    public final java.util.Set<String> hiddenCode = new java.util.TreeSet<String>();

    public String label() {
      return name + (dblink == null || dblink.length() == 0 ? "" : "@" + dblink);
    }
  }

}

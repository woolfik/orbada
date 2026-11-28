package pl.mpak.orbada.datamove.schema;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import pl.mpak.orbada.datamove.compare.DataCompare;
import pl.mpak.orbada.datamove.schema.SchemaModel.Code;
import pl.mpak.orbada.datamove.schema.SchemaModel.Column;
import pl.mpak.orbada.datamove.schema.SchemaModel.Constraint;
import pl.mpak.orbada.datamove.schema.SchemaModel.Index;
import pl.mpak.orbada.datamove.schema.SchemaModel.Sequence;
import pl.mpak.orbada.datamove.schema.SchemaModel.Table;

/**
 * ORBADA (I1): polecenia DDL dla bazy docelowej (Oracle, PostgreSQL, MySQL, H2, HSQLDB, Derby, Firebird, SQLite,
 * pozostale - SQL standardowy). Nazwy obiektow bez schematu - skrypt dla biezacego schematu.
 */
public class SchemaDdl {

  /** Slowa zastrzezone - nazwy kolumn/tabel z nimi zawsze w cudzyslowie */
  private static final Set<String> RESERVED = new HashSet<String>(Arrays.asList((
    "ACCESS ADD ALL ALTER AND ANY AS ASC AUDIT BETWEEN BY CHAR CHECK CLUSTER COLUMN COMMENT COMPRESS CONNECT CREATE"
    + " CURRENT DATE DECIMAL DEFAULT DELETE DESC DISTINCT DROP ELSE EXCLUSIVE EXISTS FILE FLOAT FOR FROM GRANT GROUP"
    + " HAVING IDENTIFIED IMMEDIATE IN INCREMENT INDEX INITIAL INSERT INTEGER INTERSECT INTO IS KEY LEVEL LIKE LOCK LONG"
    + " MAXEXTENTS MINUS MLSLABEL MODE MODIFY NOAUDIT NOCOMPRESS NOT NOWAIT NULL NUMBER OF OFFLINE ON ONLINE OPTION OR"
    + " ORDER PCTFREE PRIOR PUBLIC RAW RENAME RESOURCE REVOKE ROW ROWID ROWNUM ROWS SELECT SESSION SET SHARE SIZE"
    + " SMALLINT START SUCCESSFUL SYNONYM SYSDATE TABLE THEN TIME TIMESTAMP TO TRIGGER UID UNION UNIQUE UPDATE USER"
    + " VALIDATE VALUE VALUES VARCHAR VARCHAR2 VIEW WHENEVER WHERE WITH").split(" ")));

  private static final Pattern ORACLE_PLAIN = Pattern.compile("[A-Z][A-Z0-9_$#]*");

  final DataCompare.Dialect d;
  final boolean oracle;
  final boolean pg;
  final boolean mysql;
  final boolean h2;
  final boolean hsql;
  final boolean derby;
  final boolean firebird;
  final boolean sqlite;

  public SchemaDdl(DataCompare.Dialect d) {
    this.d = d;
    String p = d.product.toLowerCase(Locale.ROOT);
    oracle = p.contains("oracle");
    pg = p.contains("postgres");
    mysql = p.contains("mysql") || p.contains("mariadb");
    h2 = p.equals("h2") || p.startsWith("h2 ");
    hsql = p.contains("hsql");
    derby = p.contains("derby");
    firebird = p.contains("firebird");
    sqlite = p.contains("sqlite");
  }

  public boolean isOracle() {
    return oracle;
  }

  /** Nazwa Oracle - w cudzyslowie, gdy nie jest zwyklym identyfikatorem wielkimi literami albo jest zastrzezona */
  public static String quoteOracle(String name) {
    if (ORACLE_PLAIN.matcher(name).matches() && !RESERVED.contains(name)) {
      return name;
    }
    return "\"" + name.replace("\"", "\"\"") + "\"";
  }

  public String id(String name) {
    if (RESERVED.contains(name.toUpperCase(Locale.ROOT)) && d.quote.length() > 0) {
      String close = d.quote.equals("[") ? "]" : d.quote;
      return d.quote + name.replace(close, close + close) + close;
    }
    return DataCompare.identifier(d, name);
  }

  private String ids(List<String> names) {
    StringBuilder sb = new StringBuilder();
    for (String n : names) {
      sb.append(sb.length() > 0 ? ", " : "").append(id(n));
    }
    return sb.toString();
  }

  // ------------------------------------------------------------------ tabele i kolumny

  public String columnDef(Column c) {
    StringBuilder sb = new StringBuilder(id(c.name)).append(' ').append(c.type);
    if (c.virtual != null) {
      return sb.append(" GENERATED ALWAYS AS (").append(c.virtual).append(") VIRTUAL").toString();
    }
    if (c.identity != null) {
      sb.append(" GENERATED ").append(c.identity).append(" AS IDENTITY");
    } else if (c.defaultValue != null) {
      sb.append(" DEFAULT ").append(c.defaultValue);
    }
    if (!c.nullable) {
      sb.append(" NOT NULL");
    }
    return sb.toString();
  }

  public String createTable(Table t) {
    StringBuilder sb = new StringBuilder("CREATE TABLE ").append(id(t.name)).append(" (\n");
    int i = 0;
    for (Column c : t.columns.values()) {
      sb.append(i++ > 0 ? ",\n" : "").append("  ").append(columnDef(c));
    }
    return sb.append("\n)").toString();
  }

  /** Pelna definicja tabeli z ograniczeniami i indeksami - do podgladu */
  public String tablePreview(Table t) {
    StringBuilder sb = new StringBuilder(createTable(t)).append(";\n");
    for (Constraint c : t.constraints) {
      sb.append(addConstraint(t, c)).append(";\n");
    }
    for (Index i : t.indexes) {
      sb.append(createIndex(t, i)).append(";\n");
    }
    return sb.toString();
  }

  public String addColumn(Table t, Column c) {
    return "ALTER TABLE " + id(t.name) + (oracle || firebird ? " ADD " : " ADD COLUMN ") + columnDef(c);
  }

  public String dropColumn(Table t, Column c) {
    return "ALTER TABLE " + id(t.name) + (firebird ? " DROP " : " DROP COLUMN ") + id(c.name);
  }

  /**
   * Zmiana kolumny tgt na src. Zmieniane tylko rozne cechy (Oracle nie pozwala np. ustawic NOT NULL ponownie).
   * Zmiana kolumny wirtualnej / identity - komentarz (wymaga recznej zmiany).
   */
  public List<String> modifyColumn(Table t, Column src, Column tgt, boolean typeDiff, boolean nullDiff, boolean defaultDiff) {
    List<String> list = new ArrayList<String>();
    String table = "ALTER TABLE " + id(t.name);
    String col = id(src.name);
    if (sqlite) {
      list.add("-- " + table + ": " + col + " - SQLite nie zmienia kolumn, potrzebna przebudowa tabeli");
      return list;
    }
    if (mysql || h2) {
      // pelna definicja kolumny
      list.add(table + (mysql ? " MODIFY COLUMN " : " ALTER COLUMN ") + columnDef(src));
      return list;
    }
    if (oracle) {
      if (typeDiff) {
        list.add(table + " MODIFY (" + col + " " + src.type + ")");
      }
      if (defaultDiff) {
        list.add(table + " MODIFY (" + col + " DEFAULT " + (src.defaultValue == null ? "NULL" : src.defaultValue) + ")");
      }
      if (nullDiff) {
        list.add(table + " MODIFY (" + col + (src.nullable ? " NULL" : " NOT NULL") + ")");
      }
      return list;
    }
    String alter = table + (firebird ? " ALTER " : " ALTER COLUMN ") + col;
    if (typeDiff) {
      list.add(alter + (pg || firebird ? " TYPE " : " SET DATA TYPE ") + src.type);
    }
    if (defaultDiff) {
      if (src.defaultValue == null) {
        list.add(alter + " DROP DEFAULT");
      } else {
        list.add(alter + (derby ? " DEFAULT " : " SET DEFAULT ") + src.defaultValue);
      }
    }
    if (nullDiff) {
      if (derby) {
        list.add(alter + (src.nullable ? " NULL" : " NOT NULL"));
      } else if (pg || firebird) {
        list.add(alter + (src.nullable ? " DROP NOT NULL" : " SET NOT NULL"));
      } else {
        list.add(alter + (src.nullable ? " SET NULL" : " SET NOT NULL"));
      }
    }
    return list;
  }

  public String dropTable(Table t) {
    return "DROP TABLE " + id(t.name) + (oracle ? " CASCADE CONSTRAINTS" : "");
  }

  // ------------------------------------------------------------------ ograniczenia i indeksy

  public String constraintDef(Constraint c) {
    StringBuilder sb = new StringBuilder();
    if (!c.generatedName && c.name != null) {
      sb.append("CONSTRAINT ").append(id(c.name)).append(' ');
    }
    switch (c.kind) {
      case SchemaModel.PRIMARY:
        return sb.append("PRIMARY KEY (").append(ids(c.columns)).append(')').toString();
      case SchemaModel.UNIQUE:
        return sb.append("UNIQUE (").append(ids(c.columns)).append(')').toString();
      case SchemaModel.FOREIGN:
        sb.append("FOREIGN KEY (").append(ids(c.columns)).append(") REFERENCES ");
        if (c.refSchema != null) {
          sb.append(id(c.refSchema)).append('.');
        }
        sb.append(id(c.refTable)).append(" (").append(ids(c.refColumns)).append(')');
        if (c.deleteRule != null) {
          sb.append(" ON DELETE ").append(c.deleteRule);
        }
        return sb.toString();
      default:
        return sb.append("CHECK (").append(c.condition).append(')').toString();
    }
  }

  public String addConstraint(Table t, Constraint c) {
    return "ALTER TABLE " + id(t.name) + " ADD " + constraintDef(c);
  }

  public String dropConstraint(Table t, Constraint c) {
    String table = "ALTER TABLE " + id(t.name);
    if (mysql) {
      switch (c.kind) {
        case SchemaModel.PRIMARY:
          return table + " DROP PRIMARY KEY";
        case SchemaModel.FOREIGN:
          return table + " DROP FOREIGN KEY " + id(c.name);
        case SchemaModel.UNIQUE:
          return table + " DROP INDEX " + id(c.name);
        default:
          return table + " DROP CHECK " + id(c.name);
      }
    }
    if (c.name == null) {
      return c.kind == SchemaModel.PRIMARY ? table + " DROP PRIMARY KEY" : "-- " + table + ": ograniczenie bez nazwy";
    }
    return table + " DROP CONSTRAINT " + id(c.name);
  }

  public String createIndex(Table t, Index i) {
    StringBuilder sb = new StringBuilder("CREATE ");
    if (i.unique) {
      sb.append("UNIQUE ");
    } else if (i.bitmap) {
      sb.append("BITMAP ");
    }
    sb.append("INDEX ").append(id(i.name)).append(" ON ").append(id(t.name)).append(" (");
    int n = 0;
    for (String c : i.columns) {
      boolean desc = c.endsWith(" DESC");
      String col = desc ? c.substring(0, c.length() - 5) : c;
      // wyrazenia (Oracle, z nawiasem lub cudzyslowem) bez zmian, nazwy kolumn przez id()
      boolean expr = col.indexOf('(') >= 0 || col.indexOf('"') >= 0 || col.indexOf(' ') >= 0;
      sb.append(n++ > 0 ? ", " : "").append(expr ? col : id(col)).append(desc ? " DESC" : "");
    }
    return sb.append(')').toString();
  }

  public String dropIndex(Table t, Index i) {
    return "DROP INDEX " + id(i.name) + (mysql ? " ON " + id(t.name) : "");
  }

  // ------------------------------------------------------------------ sekwencje

  public String createSequence(Sequence q) {
    StringBuilder sb = new StringBuilder("CREATE SEQUENCE ").append(id(q.name));
    if (q.lastNumber != null) {
      sb.append(" START WITH ").append(q.lastNumber.toPlainString());
    }
    return sb.append(sequenceOptions(q)).toString();
  }

  public String alterSequence(Sequence q) {
    return "ALTER SEQUENCE " + id(q.name) + sequenceOptions(q);
  }

  private String sequenceOptions(Sequence q) {
    StringBuilder sb = new StringBuilder();
    if (q.increment != null) {
      sb.append(" INCREMENT BY ").append(q.increment.toPlainString());
    }
    if (q.minValue != null) {
      sb.append(" MINVALUE ").append(q.minValue.toPlainString());
    }
    if (q.maxValue != null) {
      sb.append(" MAXVALUE ").append(q.maxValue.toPlainString());
    }
    sb.append(q.cache > 1 ? " CACHE " + q.cache : " NOCACHE");
    sb.append(q.cycle ? " CYCLE" : " NOCYCLE");
    sb.append(q.order ? " ORDER" : " NOORDER");
    return sb.toString();
  }

  public String dropSequence(Sequence q) {
    return "DROP SEQUENCE " + id(q.name);
  }

  // ------------------------------------------------------------------ widoki i kod

  /** CREATE OR REPLACE VIEW; null gdy baza nie podala tresci widoku */
  public String createView(Code v) {
    if (v.text == null) {
      return null;
    }
    StringBuilder sb = new StringBuilder("CREATE OR REPLACE ");
    if (oracle) {
      sb.append("FORCE ");
    }
    sb.append("VIEW ").append(id(v.name));
    if (!v.columns.isEmpty()) {
      sb.append(" (").append(ids(v.columns)).append(')');
    }
    return sb.append(" AS\n").append(v.text).toString();
  }

  public String dropView(Code v) {
    return "DROP VIEW " + id(v.name);
  }

  /** Kod PL/SQL (Oracle): CREATE OR REPLACE + tekst ze slownika */
  public String createCode(Code c) {
    return "CREATE OR REPLACE " + c.text;
  }

  public String dropCode(Code c) {
    return "DROP " + c.type + " " + id(c.name);
  }

}

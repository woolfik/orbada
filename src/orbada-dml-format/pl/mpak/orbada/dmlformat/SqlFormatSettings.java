package pl.mpak.orbada.dmlformat;

import pl.mpak.orbada.plugins.IApplication;
import pl.mpak.orbada.plugins.ISettings;
import pl.mpak.orbada.util.sql.SqlFormatter;

/**
 * ORBADA (I5): ustawienia formatera SQL (Ustawienia > Universal > Formatowanie SQL).
 */
public final class SqlFormatSettings {

  public final static String settingsName = "orbada-sql-format";
  public final static String SET_KeywordCase = "keyword-case";
  public final static String SET_Indent = "indent";
  public final static String SET_BreakLists = "break-lists";
  public final static String SET_JoinOnSameLine = "join-on-same-line";

  private SqlFormatSettings() {
  }

  public static SqlFormatter.Options options(IApplication application) {
    SqlFormatter.Options o = new SqlFormatter.Options();
    if (application == null) {
      return o;
    }
    ISettings s = application.getSettings(settingsName);
    if (s == null) {
      return o;
    }
    try {
      o.keywordCase = SqlFormatter.KeywordCase.valueOf(s.getValue(SET_KeywordCase, o.keywordCase.name()));
    } catch (IllegalArgumentException ex) {
      // zostaje domyslna
    }
    long indent = s.getValue(SET_Indent, Long.valueOf(o.indent));
    o.indent = (int)Math.max(1, Math.min(8, indent));
    o.breakLists = s.getValue(SET_BreakLists, Boolean.valueOf(o.breakLists));
    o.joinOnSameLine = s.getValue(SET_JoinOnSameLine, Boolean.valueOf(o.joinOnSameLine));
    return o;
  }

  public static void store(IApplication application, SqlFormatter.Options o) {
    ISettings s = application == null ? null : application.getSettings(settingsName);
    if (s == null) {
      return;
    }
    s.setValue(SET_KeywordCase, o.keywordCase.name());
    s.setValue(SET_Indent, Long.valueOf(o.indent));
    s.setValue(SET_BreakLists, Boolean.valueOf(o.breakLists));
    s.setValue(SET_JoinOnSameLine, Boolean.valueOf(o.joinOnSameLine));
    s.store();
  }

}

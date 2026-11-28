package pl.mpak.sky.gui.swing;

import java.awt.Color;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import javax.swing.UIManager;
import pl.mpak.sky.gui.swing.syntax.SyntaxDocument;
import pl.mpak.sky.gui.swing.syntax.SyntaxStyle;

/**
 * Ciemny wyglad (I7): rozpoznanie ciemnego Look And Feel i kolory domyslne edytora skladni oraz siatek danych,
 * czytelne na ciemnym tle. Wyglad moze sie zmienic w trakcie dzialania (Application.updateLAF) - applySyntax
 * przywraca wtedy jasne kolory stylow, ktore wczesniej zmienil na ciemne.
 *
 * Ustawienia kolorow zapisywane sa przy ciemnym wygladzie pod osobnymi kluczami (settingKey), zeby wlasne
 * kolory jasnego i ciemnego wygladu nie nadpisywaly sie nawzajem przy przelaczaniu.
 */
public final class DarkTheme {

  public static final String DARK_SUFFIX = "-dark";

  /** Kolory siatek danych przy ciemnym wygladzie (odpowiedniki QueryTableCellRenderer.*Color) */
  public static final Color TABLE_NUMBER = new Color(255, 120, 120);
  public static final Color TABLE_DATE = new Color(120, 200, 120);
  public static final Color TABLE_BOOL = new Color(90, 210, 220);
  public static final Color TABLE_NULL = new Color(160, 160, 160);

  private static final Map<String, Color> SYNTAX = new HashMap<String, Color>();
  /** Kolory stylow sprzed zamiany na ciemne - do przywrocenia po powrocie do jasnego wygladu */
  private static final Map<SyntaxStyle, Color> ORIGINAL = Collections.synchronizedMap(new WeakHashMap<SyntaxStyle, Color>());

  static {
    // nazwy stylow z SyntaxDocument, SQLSyntaxDocument i JavaSyntaxDocument
    syntax("Key word", 130, 180, 255);
    syntax("Operator", 130, 180, 255);
    syntax("Comment", 150, 158, 166);
    syntax("Table", 150, 200, 255);
    syntax("Local identifier", 150, 200, 255);
    syntax("Quoted name", 130, 200, 120);
    syntax("String", 130, 200, 120);
    syntax("Error", 255, 145, 145);
    syntax("Exception", 255, 145, 145);
    syntax("Sql function", 220, 200, 110);
    syntax("User function", 240, 165, 140);
    syntax("System object", 240, 165, 140);
    syntax("Data type", 90, 200, 200);
    syntax("Hint", 255, 170, 70);
    syntax("Other Chars", 210, 210, 210);
    syntax("Identifier", 210, 210, 210);
    syntax("Brackets", 210, 210, 210);
    syntax("Special Char", 210, 210, 210);
    syntax("Numeric", 240, 160, 240);
    syntax("Primitive type", 240, 160, 240);
    syntax("Command parameter", 200, 170, 255);
    syntax("Static field", 160, 185, 255);
    syntax("Class field", 160, 185, 255);
    syntax("Annotation", 190, 190, 110);
    syntax("Documentation", 150, 185, 230);
    syntax("Documentation key word", 150, 185, 230);
    syntax("Documentation html tag", 170, 170, 205);
    syntax("End of line char", 105, 105, 105);
    syntax("Gutter line number", 155, 155, 155);
    syntax("Selection Color", 70, 95, 140);
    syntax("Word Selection Color 1", 65, 65, 125);
    syntax("Word Selection Color 2", 50, 100, 55);
    syntax("Word Selection Color 3", 115, 50, 50);
    syntax("Word Selection Color 4", 105, 50, 105);
    syntax("Bookmark", 255, 145, 145);
    syntax("Bracket Selection Color", 65, 65, 125);
    syntax("Block Color", 58, 60, 64);
  }

  private DarkTheme() {
  }

  private static void syntax(String name, int r, int g, int b) {
    SYNTAX.put(name, new Color(r, g, b));
  }

  /**
   * @return true, gdy biezacy Look And Feel ma ciemne tlo (np. FlatLaf Dark, Darcula, JTatoo Noire)
   */
  public static boolean isDark() {
    Color c = UIManager.getColor("Panel.background");
    if (c == null) {
      return false;
    }
    return c.getRed() * 299 + c.getGreen() * 587 + c.getBlue() * 114 < 128000;
  }

  /**
   * @return klucz ustawienia dla biezacego wygladu: przy ciemnym z przyrostkiem DARK_SUFFIX
   */
  public static String settingKey(String key) {
    return isDark() ? key + DARK_SUFFIX : key;
  }

  /**
   * applySyntax(SyntaxStyle) dla wszystkich stylow dokumentu
   */
  public static void applySyntax(SyntaxDocument doc) {
    for (SyntaxStyle style : doc.getStyleMap().values()) {
      applySyntax(style);
    }
  }

  /**
   * Przy ciemnym wygladzie zmienia kolor stylu na ciemny odpowiednik: znany styl wg nazwy, nieznany (np. z
   * wtyczki) rozjasniony, gdy jego kolor bylby nieczytelny na ciemnym tle. Styl bez koloru (kolor tekstu
   * komponentu) zostaje bez zmian. Przy jasnym wygladzie przywraca kolor sprzed zamiany na ciemny.
   */
  public static void applySyntax(SyntaxStyle style) {
    if (style == null) {
      return;
    }
    if (!isDark()) {
      Color original;
      synchronized (ORIGINAL) {
        original = ORIGINAL.remove(style);
      }
      if (original != null) {
        style.setForeground(original);
      }
      return;
    }
    if (style.getForeground() == null) {
      return;
    }
    synchronized (ORIGINAL) {
      if (!ORIGINAL.containsKey(style)) {
        ORIGINAL.put(style, style.getForeground());
      }
    }
    Color dark = SYNTAX.get(style.getName());
    if (dark != null) {
      style.setForeground(dark);
    }
    else {
      style.setForeground(readable(style.getForeground()));
    }
  }

  /**
   * @return kolor rozjasniony w strone bieli, gdy jest zbyt ciemny dla ciemnego tla; inny bez zmian
   */
  public static Color readable(Color c) {
    if (c.getRed() * 299 + c.getGreen() * 587 + c.getBlue() * 114 >= 110000) {
      return c;
    }
    return new Color(
      c.getRed() + (255 - c.getRed()) * 55 / 100,
      c.getGreen() + (255 - c.getGreen()) * 55 / 100,
      c.getBlue() + (255 - c.getBlue()) * 55 / 100);
  }

}

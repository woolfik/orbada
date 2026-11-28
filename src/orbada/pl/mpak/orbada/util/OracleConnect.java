package pl.mpak.orbada.util;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * ORBADA (F15): polaczenie Oracle jak w SQL Developerze - bez wyboru sterownika. Uzytkownik podaje rodzaj
 * polaczenia (podstawowe: host/port/usluga albo SID, alias TNS, wallet / Cloud, wlasny URL) i role, a ta klasa
 * buduje URL sterownika thin i wlasnosci JDBC (internal_logon, oracle.net.tns_admin, oracle.net.wallet_location)
 * oraz rozpoznaje rodzaj z zapisanego URL i wlasnosci. Bez GUI - test skrypty/OracleConnectTest.java.
 */
public final class OracleConnect {

  /** Identyfikator wpisu w DRIVERS dla polaczenia Oracle bez wyboru sterownika */
  public final static String driverId = "20261128000000-0000000000000006-00000002";

  public final static String thinPrefix = "jdbc:oracle:thin:@";
  public final static String roleProperty = "internal_logon";
  public final static String walletProperty = "oracle.net.wallet_location";

  /** Role logowania (wartosci internal_logon ojdbc); pierwsza - zwykle logowanie */
  public final static String[] roles = {"", "SYSDBA", "SYSOPER", "SYSBACKUP", "SYSDG", "SYSKM", "SYSRAC", "SYSASM"};

  public enum Kind {
    /** host, port, nazwa uslugi: jdbc:oracle:thin:@//host:port/usluga */
    SERVICE,
    /** host, port, SID: jdbc:oracle:thin:@host:port:SID */
    SID,
    /** alias z tnsnames.ora: jdbc:oracle:thin:@alias (+ oracle.net.tns_admin) */
    TNS,
    /** wallet z tnsnames.ora (Autonomous Database, mTLS): alias + oracle.net.wallet_location i tns_admin */
    CLOUD,
    /** dowolny URL (deskryptor, LDAP, EZConnect z parametrami) */
    URL
  }

  /** Stan polaczenia: pola okna albo wynik rozpoznania zapisanego polaczenia */
  public static final class Spec {
    public Kind kind = Kind.SERVICE;
    public String host = "";
    public String port = "1521";
    /** nazwa uslugi, SID albo alias */
    public String database = "";
    /** katalog tnsnames.ora (TNS) albo walleta (CLOUD); pusty - TNS wykrywany automatycznie */
    public String directory = "";
    /** URL dla Kind.URL */
    public String url = "";
    /** "" albo jedna z roles */
    public String role = "";
  }

  private final static String hostRe = "(\\[[^\\]]+\\]|[^:/@()\\s\\[\\]]+)";
  private final static Pattern servicePattern = Pattern.compile("//?" + hostRe + "(?::(\\d+))?/([^:/\\s()?]+)");
  private final static Pattern serviceOldPattern = Pattern.compile(hostRe + ":(\\d+)/([^:/\\s()?]+)");
  private final static Pattern sidPattern = Pattern.compile(hostRe + ":(\\d+):([^:/\\s()?]+)");
  private final static Pattern aliasPattern = Pattern.compile("[A-Za-z0-9_.$#-]+");
  private final static Pattern descHost = Pattern.compile("(?i)\\(\\s*HOST\\s*=\\s*([^)\\s]+)");
  private final static Pattern descPort = Pattern.compile("(?i)\\(\\s*PORT\\s*=\\s*(\\d+)");

  private OracleConnect() {
  }

  /** URL sterownika thin dla stanu polaczenia */
  public static String buildUrl(Spec s) {
    String host = trim(s.host);
    String db = trim(s.database);
    String port = trim(s.port).length() == 0 ? "1521" : trim(s.port);
    switch (s.kind) {
      case SERVICE:
        return thinPrefix + "//" + host + ":" + port + "/" + db;
      case SID:
        return thinPrefix + host + ":" + port + ":" + db;
      case TNS:
      case CLOUD:
        return thinPrefix + db;
      default:
        return trim(s.url);
    }
  }

  /**
   * Rozpoznaje rodzaj polaczenia z zapisanego URL i tekstu wlasnosci JDBC (format Properties).
   * Nieznany ksztalt URL - Kind.URL z URL bez zmian.
   */
  public static Spec parse(String url, String propertiesText) {
    Spec s = new Spec();
    String u = trim(url);
    String wallet = getProperty(propertiesText, walletProperty);
    String tnsAdmin = getProperty(propertiesText, TnsNames.tnsAdminProperty);
    s.role = normalizeRole(getProperty(propertiesText, roleProperty));
    s.url = u;
    if (u.length() == 0) {
      return s;
    }
    if (!u.regionMatches(true, 0, thinPrefix, 0, thinPrefix.length())) {
      s.kind = Kind.URL;
      return s;
    }
    String rest = u.substring(thinPrefix.length());
    Matcher m;
    if (aliasPattern.matcher(rest).matches()) {
      s.database = rest;
      if (wallet != null) {
        s.kind = Kind.CLOUD;
        s.directory = wallet;
      } else {
        s.kind = Kind.TNS;
        s.directory = tnsAdmin == null ? "" : tnsAdmin;
      }
      return s;
    }
    if (wallet == null && ((m = servicePattern.matcher(rest)).matches() || (m = serviceOldPattern.matcher(rest)).matches())) {
      s.kind = Kind.SERVICE;
      s.host = m.group(1);
      s.port = m.group(2) == null ? "1521" : m.group(2);
      s.database = m.group(3);
      return s;
    }
    if (wallet == null && (m = sidPattern.matcher(rest)).matches()) {
      s.kind = Kind.SID;
      s.host = m.group(1);
      s.port = m.group(2);
      s.database = m.group(3);
      return s;
    }
    s.kind = Kind.URL;
    return s;
  }

  /**
   * Tekst wlasnosci JDBC po ustawieniu wlasnosci zarzadzanych przez okno: rola (internal_logon), katalog TNS
   * i walleta. Pozostale wlasnosci uzytkownika zostaja bez zmian.
   */
  public static String applyProperties(String propertiesText, Spec s) {
    String text = propertiesText == null ? "" : propertiesText;
    text = setOrRemove(text, roleProperty, trim(s.role).length() == 0 ? null : trim(s.role).toLowerCase(Locale.ROOT));
    String dir = trim(s.directory).replace('\\', '/');
    switch (s.kind) {
      case SERVICE:
      case SID:
        text = setOrRemove(text, TnsNames.tnsAdminProperty, null);
        text = setOrRemove(text, walletProperty, null);
        break;
      case TNS:
        text = setOrRemove(text, TnsNames.tnsAdminProperty, dir.length() == 0 ? null : dir);
        text = setOrRemove(text, walletProperty, null);
        break;
      case CLOUD:
        text = setOrRemove(text, TnsNames.tnsAdminProperty, dir.length() == 0 ? null : dir);
        text = setOrRemove(text, walletProperty, dir.length() == 0 ? null : dir);
        break;
      default:
        // wlasny URL: katalogi TNS i walleta zostaja, jak je wpisal uzytkownik
        break;
    }
    return text;
  }

  /** Host z URL albo z opisu aliasu w tnsnames.ora (do nazwy polaczenia {user}@{host}); "" - nieznany */
  public static String hostOf(String descriptor) {
    if (descriptor == null) {
      return "";
    }
    Matcher m = descHost.matcher(descriptor);
    return m.find() ? m.group(1) : "";
  }

  /** Port z opisu aliasu; "" - nieznany */
  public static String portOf(String descriptor) {
    if (descriptor == null) {
      return "";
    }
    Matcher m = descPort.matcher(descriptor);
    return m.find() ? m.group(1) : "";
  }

  /** Aliasy z tnsnames.ora w katalogu (posortowane bez wzgledu na wielkosc liter); brak pliku - pusta lista */
  public static List<String> aliases(File dir) {
    List<String> result = new ArrayList<String>();
    if (dir == null || !new File(dir, TnsNames.fileName).isFile()) {
      return result;
    }
    try {
      result.addAll(TnsNames.parse(new File(dir, TnsNames.fileName)).keySet());
    } catch (IOException ex) {
      return result;
    }
    java.util.Collections.sort(result, String.CASE_INSENSITIVE_ORDER);
    return result;
  }

  /** Czy katalog to wallet z auto-logowaniem (cwallet.sso) */
  public static boolean isWalletDir(File dir) {
    return dir != null && new File(dir, "cwallet.sso").isFile();
  }

  /**
   * Rozpakowuje zip walleta (np. Wallet_mojabaza.zip z Autonomous Database) do base/nazwa-zipa i zwraca ten
   * katalog. Istniejacy katalog jest nadpisywany. Wpisy wychodzace poza katalog (../, sciezki bezwzgledne) i
   * zip bez cwallet.sso - wyjatek.
   */
  public static File unpackWallet(File zip, File base) throws IOException {
    String name = zip.getName().replaceFirst("(?i)\\.zip$", "").replaceAll("[^A-Za-z0-9_.-]", "_");
    if (name.length() == 0 || name.startsWith(".")) {
      name = "wallet" + name;
    }
    File dest = new File(base, name).getCanonicalFile();
    File tmp = new File(base, name + ".tmp").getCanonicalFile();
    deleteTree(tmp);
    if (!tmp.mkdirs()) {
      throw new IOException("Cannot create directory " + tmp);
    }
    try {
      ZipFile zf = new ZipFile(zip);
      try {
        Enumeration<? extends ZipEntry> en = zf.entries();
        while (en.hasMoreElements()) {
          ZipEntry e = en.nextElement();
          String entry = e.getName().replace('\\', '/');
          File out = new File(tmp, entry).getCanonicalFile();
          if (!out.getPath().startsWith(tmp.getPath() + File.separator)) {
            throw new IOException("Invalid entry in " + zip.getName() + ": " + e.getName());
          }
          if (e.isDirectory()) {
            out.mkdirs();
            continue;
          }
          out.getParentFile().mkdirs();
          InputStream in = zf.getInputStream(e);
          try {
            OutputStream os = new FileOutputStream(out);
            try {
              byte[] buf = new byte[8192];
              int n;
              while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
              }
            } finally {
              os.close();
            }
          } finally {
            in.close();
          }
        }
      } finally {
        zf.close();
      }
      // wallet bywa w podkatalogu zipa - bierzemy katalog z cwallet.sso
      File walletDir = findWallet(tmp, 3);
      if (walletDir == null) {
        throw new IOException("No cwallet.sso in " + zip.getName());
      }
      deleteTree(dest);
      if (walletDir.equals(tmp)) {
        if (!tmp.renameTo(dest)) {
          throw new IOException("Cannot create directory " + dest);
        }
      } else if (!walletDir.renameTo(dest)) {
        throw new IOException("Cannot create directory " + dest);
      }
      return dest;
    } finally {
      deleteTree(tmp);
    }
  }

  private static File findWallet(File dir, int depth) {
    if (isWalletDir(dir)) {
      return dir;
    }
    File[] list = depth > 0 ? dir.listFiles() : null;
    if (list != null) {
      for (File f : list) {
        if (f.isDirectory()) {
          File w = findWallet(f, depth - 1);
          if (w != null) {
            return w;
          }
        }
      }
    }
    return null;
  }

  static void deleteTree(File f) {
    File[] list = f.isDirectory() ? f.listFiles() : null;
    if (list != null) {
      for (File c : list) {
        deleteTree(c);
      }
    }
    f.delete();
  }

  /** Rola w postaci z listy roles (wielkie litery); nieznana albo pusta - "" */
  public static String normalizeRole(String role) {
    String r = trim(role).toUpperCase(Locale.ROOT);
    for (String x : roles) {
      if (x.equals(r)) {
        return x;
      }
    }
    return "";
  }

  /** Wartosc klucza z tekstu w formacie Properties albo null */
  public static String getProperty(String text, String key) {
    if (text == null) {
      return null;
    }
    java.util.Properties p = new java.util.Properties();
    try {
      p.load(new java.io.StringReader(text));
    } catch (Exception ex) {
      return null;
    }
    String v = p.getProperty(key);
    return v == null || v.trim().length() == 0 ? null : v.trim();
  }

  /**
   * Ustawia klucz=wartosc (value != null) albo usuwa klucz (value == null) w tekscie w formacie Properties;
   * pozostale linie bez zmian, bez pustych linii. Wartosc zapisywana z ukosnikami zamiast "\" (znak ucieczki).
   */
  public static String setOrRemove(String text, String key, String value) {
    StringBuilder sb = new StringBuilder();
    for (String line : (text == null ? "" : text).split("\r?\n", -1)) {
      String t = line.trim();
      if (t.length() == 0) {
        continue;
      }
      int sep = -1;
      for (int i = 0; i < t.length(); i++) {
        char c = t.charAt(i);
        if (c == '=' || c == ':' || Character.isWhitespace(c)) {
          sep = i;
          break;
        }
      }
      String k = sep < 0 ? t : t.substring(0, sep);
      if (k.equals(key)) {
        continue;
      }
      if (sb.length() > 0) {
        sb.append('\n');
      }
      sb.append(line);
    }
    if (value != null) {
      if (sb.length() > 0) {
        sb.append('\n');
      }
      sb.append(key).append('=').append(value.replace('\\', '/'));
    }
    return sb.toString();
  }

  private static String trim(String s) {
    return s == null ? "" : s.trim();
  }

}

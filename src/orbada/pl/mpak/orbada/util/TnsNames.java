package pl.mpak.orbada.util;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ORBADA Fuerteventura (F1): pliki tnsnames.ora - wyszukiwanie katalogu i lista aliasow.
 * <p>Obsluguje komentarze (#), kilka aliasow dla jednego opisu (A, B = (...)), dowolnie zagniezdzone
 * nawiasy i dolaczanie plikow (IFILE = sciezka). Nie wymaga klienta Oracle.
 */
public final class TnsNames {

  /** Wlasnosc polaczenia ojdbc wskazujaca katalog z tnsnames.ora */
  public final static String tnsAdminProperty = "oracle.net.tns_admin";
  public final static String fileName = "tnsnames.ora";

  /** URL ojdbc "thin" z samym aliasem TNS (bez host:port, //, opisu w nawiasach) */
  private final static Pattern aliasUrl = Pattern.compile("(?i)jdbc:oracle:thin:@[A-Za-z0-9_.$#-]+");
  private final static int maxIncludeDepth = 8;
  /** Wielkosc liter w sciezkach nie ma znaczenia tylko na Windows */
  private final static boolean windows = System.getProperty("os.name", "").toLowerCase().startsWith("windows");

  private TnsNames() {
  }

  /** Katalog kandydujacy na TNS_ADMIN i skad o nim wiadomo (klucz zrodla: TnsAliasDialog-source-...) */
  public static final class Candidate {
    public final File dir;
    public final String source;
    Candidate(File dir, String source) {
      this.dir = dir;
      this.source = source;
    }
  }

  /** Zrodla kandydatow */
  public final static String sourceConnection = "connection";
  public final static String sourceSystem = "system";
  public final static String sourceEnvTnsAdmin = "env-tns-admin";
  public final static String sourceTnsping = "tnsping";
  public final static String sourceRegistryTnsAdmin = "registry-tns-admin";
  public final static String sourceEnvOracleHome = "env-oracle-home";
  public final static String sourceRegistryOracleHome = "registry-oracle-home";
  public final static String sourcePath = "path";

  /**
   * Katalogi, w ktorych szukamy tnsnames.ora (bez uruchamiania procesow): wlasnosc polaczenia oracle.net.tns_admin,
   * wlasnosc systemowa, zmienna TNS_ADMIN, ORACLE_HOME/network/admin. Bez duplikatow; tylko istniejace.
   * Pelne wykrywanie (tnsping, rejestr Windows, PATH): candidates(..., true).
   */
  public static List<File> candidateDirs(Properties connectionProperties) {
    List<File> result = new ArrayList<File>();
    for (Candidate c : candidates(connectionProperties, false)) {
      result.add(c.dir);
    }
    return result;
  }

  /**
   * Jak candidateDirs, ze zrodlem kazdego katalogu.
   * @param detect true - takze tnsping, rejestr Windows i PATH (uruchamia procesy przy pierwszym wywolaniu,
   * potem wynik z pamieci); false - tylko wlasnosci i zmienne srodowiskowe (natychmiast)
   */
  public static List<Candidate> candidates(Properties connectionProperties, boolean detect) {
    List<Candidate> raw = new ArrayList<Candidate>();
    if (connectionProperties != null) {
      add(raw, connectionProperties.getProperty(tnsAdminProperty), sourceConnection);
    }
    add(raw, System.getProperty(tnsAdminProperty), sourceSystem);
    add(raw, System.getenv("TNS_ADMIN"), sourceEnvTnsAdmin);
    Detection d = detect ? detection() : null;
    if (d != null && d.tnspingDir != null) {
      add(raw, d.tnspingDir.getPath(), sourceTnsping);
    }
    if (d != null) {
      for (String dir : d.registryTnsAdmin) {
        add(raw, dir, sourceRegistryTnsAdmin);
      }
    }
    add(raw, adminDir(System.getenv("ORACLE_HOME")), sourceEnvOracleHome);
    if (d != null) {
      for (String home : d.registryOracleHomes) {
        add(raw, adminDir(home), sourceRegistryOracleHome);
      }
      for (String dir : d.pathAdminDirs) {
        add(raw, dir, sourcePath);
      }
    }
    List<Candidate> result = new ArrayList<Candidate>();
    Set<String> seen = new HashSet<String>();
    for (Candidate c : raw) {
      if (c.dir.isDirectory() && seen.add(windows ? c.dir.getAbsolutePath().toLowerCase(Locale.ROOT) : c.dir.getAbsolutePath())) {
        result.add(c);
      }
    }
    return result;
  }

  private static void add(List<Candidate> list, String path, String source) {
    if (!isBlank(path)) {
      list.add(new Candidate(new File(path.trim()), source));
    }
  }

  private static String adminDir(String oracleHome) {
    return isBlank(oracleHome) ? null : new File(new File(oracleHome.trim(), "network"), "admin").getPath();
  }

  /** Wynik wykrywania klienta Oracle (tnsping, rejestr, PATH) - liczony raz na sesje */
  public static final class Detection {
    /** tnsping z PATH albo z ORACLE_HOME/bin; null - brak */
    public final File tnsping;
    /** Katalog sqlnet.ora uzywany przez tnsping; null - tnsping go nie zglosil */
    public final File tnspingDir;
    final List<String> registryTnsAdmin;
    final List<String> registryOracleHomes;
    final List<String> pathAdminDirs;
    Detection(File tnsping, File tnspingDir, List<String> registryTnsAdmin, List<String> registryOracleHomes, List<String> pathAdminDirs) {
      this.tnsping = tnsping;
      this.tnspingDir = tnspingDir;
      this.registryTnsAdmin = registryTnsAdmin;
      this.registryOracleHomes = registryOracleHomes;
      this.pathAdminDirs = pathAdminDirs;
    }
  }

  private static Detection detection;

  /** Wykrycie klienta Oracle; pierwsze wywolanie uruchamia reg i tnsping (do kilku sekund), kolejne - z pamieci */
  public static synchronized Detection detection() {
    if (detection == null) {
      List<String> regTnsAdmin = new ArrayList<String>();
      List<String> regHomes = new ArrayList<String>();
      if (windows) {
        // pelna sciezka: reg.exe z katalogu biezacego albo z PATH moglby byc podstawiony
        String systemRoot = System.getenv("SystemRoot");
        String reg = new File(new File(isBlank(systemRoot) ? "C:\\Windows" : systemRoot, "System32"), "reg.exe").getPath();
        for (String key : new String[] {"HKLM\\SOFTWARE\\ORACLE", "HKLM\\SOFTWARE\\WOW6432Node\\ORACLE", "HKCU\\SOFTWARE\\ORACLE"}) {
          regTnsAdmin.addAll(registryValues(run(5000, null, reg, "query", key, "/s", "/v", "TNS_ADMIN"), "TNS_ADMIN"));
          regHomes.addAll(registryValues(run(5000, null, reg, "query", key, "/s", "/v", "ORACLE_HOME"), "ORACLE_HOME"));
        }
      }
      List<String> pathDirs = new ArrayList<String>();
      File tnsping = null;
      String path = System.getenv("PATH");
      if (path != null) {
        for (String entry : path.split(Pattern.quote(File.pathSeparator))) {
          if (isBlank(entry)) {
            continue;
          }
          File dir = new File(entry.trim().replace("\"", ""));
          File exe = new File(dir, executable("tnsping"));
          if (tnsping == null && exe.isFile()) {
            tnsping = exe;
          }
          String admin = clientAdminDir(dir);
          if (admin != null) {
            pathDirs.add(admin);
          }
        }
      }
      List<String> homes = new ArrayList<String>(regHomes);
      homes.add(0, System.getenv("ORACLE_HOME"));
      for (int i = 0; tnsping == null && i < homes.size(); i++) {
        if (!isBlank(homes.get(i))) {
          File exe = new File(new File(homes.get(i).trim(), "bin"), executable("tnsping"));
          tnsping = exe.isFile() ? exe : null;
        }
      }
      File tnspingDir = null;
      if (tnsping != null) {
        // nieistniejacy alias: tnsping niczego nie rozwiaze, ale wypisze uzywany sqlnet.ora
        tnspingDir = sqlnetDir(run(5000, null, tnsping.getPath(), "ORBADA_TNSPING_PROBE"));
      }
      detection = new Detection(tnsping, tnspingDir, regTnsAdmin, regHomes, pathDirs);
    }
    return detection;
  }

  /** Katalog network/admin klienta Oracle lezacego w katalogu z PATH (ORACLE_HOME/bin albo Instant Client); null - to nie klient */
  static String clientAdminDir(File dir) {
    boolean client = new File(dir, executable("tnsping")).isFile() || new File(dir, executable("sqlplus")).isFile()
      || new File(dir, "oci.dll").isFile() || new File(dir, "libclntsh.so").isFile() || new File(dir, "libclntsh.dylib").isFile();
    if (!client) {
      return null;
    }
    File home = "bin".equalsIgnoreCase(dir.getName()) && dir.getParentFile() != null ? dir.getParentFile() : dir;
    return adminDir(home.getPath());
  }

  private static String executable(String name) {
    return windows ? name + ".exe" : name;
  }

  private final static Pattern registryLine = Pattern.compile("^\\s+(\\S+)\\s+REG_(EXPAND_)?SZ\\s+(.+?)\\s*$");
  private final static Pattern envVariable = Pattern.compile("%([^%]+)%");

  /** Wartosci z wyniku "reg query ... /s /v nazwa" (REG_EXPAND_SZ z rozwinietymi %ZMIENNYMI%) */
  static List<String> registryValues(String output, String name) {
    List<String> result = new ArrayList<String>();
    if (output == null) {
      return result;
    }
    for (String line : output.split("\\r?\\n")) {
      Matcher m = registryLine.matcher(line);
      if (m.matches() && m.group(1).equalsIgnoreCase(name)) {
        String value = m.group(3);
        if (m.group(2) != null) {
          StringBuffer sb = new StringBuffer();
          Matcher v = envVariable.matcher(value);
          while (v.find()) {
            String env = System.getenv(v.group(1));
            v.appendReplacement(sb, Matcher.quoteReplacement(env == null ? v.group() : env));
          }
          v.appendTail(sb);
          value = sb.toString();
        }
        result.add(value);
      }
    }
    return result;
  }

  /**
   * Katalog sqlnet.ora z wyniku tnsping ("Used parameter files:" i sciezka; naglowek bywa przetlumaczony
   * przez NLS_LANG, wiec szukamy samej linii konczacej sie na sqlnet.ora); null - brak
   */
  static File sqlnetDir(String output) {
    if (output == null) {
      return null;
    }
    for (String line : output.split("\\r?\\n")) {
      String l = line.trim();
      if (l.toLowerCase(Locale.ROOT).endsWith("sqlnet.ora")) {
        File parent = new File(l).getParentFile();
        if (parent != null && parent.isDirectory()) {
          return parent;
        }
      }
    }
    return null;
  }

  /** tnsping aliasu z katalogiem tnsnames.ora w TNS_ADMIN; wynik (stdout i stderr) albo null, gdy tnsping niedostepny */
  public static String tnsping(String alias, File tnsAdmin) {
    Detection d = detection();
    if (d.tnsping == null) {
      return null;
    }
    return run(20000, tnsAdmin, d.tnsping.getPath(), alias);
  }

  /** Uruchamia program (bez powloki); wynik albo null przy bledzie uruchomienia; po czasie proces jest zabijany */
  static String run(long timeoutMs, File tnsAdmin, String... command) {
    try {
      ProcessBuilder pb = new ProcessBuilder(command);
      pb.redirectErrorStream(true);
      if (tnsAdmin != null) {
        pb.environment().put("TNS_ADMIN", tnsAdmin.getAbsolutePath());
      }
      final Process process = pb.start();
      process.getOutputStream().close();
      final ByteArrayOutputStream out = new ByteArrayOutputStream();
      Thread reader = new Thread(new Runnable() {
        public void run() {
          byte[] buf = new byte[4096];
          InputStream in = process.getInputStream();
          try {
            for (int n; (n = in.read(buf)) > 0; ) {
              synchronized (out) {
                out.write(buf, 0, n);
              }
            }
          } catch (IOException ex) {
            // proces zabity - zostaje to, co juz przeczytano
          } finally {
            try {
              in.close();
            } catch (IOException ex) {
              // bez znaczenia
            }
          }
        }
      }, "orbada-tns-run");
      reader.setDaemon(true);
      reader.start();
      if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
        process.destroy();
        if (!process.waitFor(1, TimeUnit.SECONDS)) {
          process.destroyForcibly().waitFor(2, TimeUnit.SECONDS);
        }
      }
      reader.join(1000);
      synchronized (out) {
        return new String(out.toByteArray(), Charset.defaultCharset());
      }
    } catch (IOException ex) {
      return null;
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      return null;
    }
  }

  /**
   * Pierwszy katalog z kandydatow, ktory zawiera tnsnames.ora, albo null. Najpierw zrodla szybkie, dopiero gdy
   * zaden nie ma pliku - pelne wykrywanie (tnsping, rejestr, PATH; procesy tylko raz na sesje)
   */
  public static File findTnsAdmin(Properties connectionProperties) {
    for (boolean detect : new boolean[] {false, true}) {
      for (Candidate c : candidates(connectionProperties, detect)) {
        if (new File(c.dir, fileName).isFile()) {
          return c.dir;
        }
      }
    }
    return null;
  }

  /**
   * Gdy URL to sam alias TNS, a polaczenie nie wskazuje katalogu tnsnames.ora, ustawia
   * oracle.net.tns_admin na pierwszy znaleziony katalog (ojdbc sam go nie szuka w ORACLE_HOME).
   * @return ustawiony katalog albo null, gdy nic nie zmieniono
   */
  public static File applyDefaultTnsAdmin(String url, Properties connectionProperties) {
    if (url == null || connectionProperties == null || !aliasUrl.matcher(url.trim()).matches()) {
      return null;
    }
    if (!isBlank(connectionProperties.getProperty(tnsAdminProperty)) || !isBlank(System.getProperty(tnsAdminProperty))) {
      return null;
    }
    File dir = findTnsAdmin(connectionProperties);
    if (dir != null) {
      connectionProperties.setProperty(tnsAdminProperty, dir.getAbsolutePath());
    }
    return dir;
  }

  /**
   * Aliasy z pliku (z dolaczonymi plikami IFILE). Klucz: alias tak jak w pliku, wartosc: opis polaczenia
   * w jednej linii. Przy powtorzonym aliasie obowiazuje ostatni wpis - tak rozwiazuje go ojdbc (sprawdzone na
   * ojdbc11 23.26), ktorym Orbada sie laczy. Bledy plikow dolaczanych
   * sa pomijane, blad pliku glownego - wyjatek.
   */
  public static Map<String, String> parse(File file) throws IOException {
    Map<String, String> result = new LinkedHashMap<String, String>();
    parse(file, result, new HashSet<String>(), 0);
    return result;
  }

  private static void parse(File file, Map<String, String> result, Set<String> visited, int depth) throws IOException {
    if (!visited.add(windows ? file.getCanonicalPath().toLowerCase() : file.getCanonicalPath())) {
      return;
    }
    // nazwy i opisy sa ASCII; kodowanie systemu jest wazne tylko dla sciezek IFILE z polskimi znakami
    String text = new String(Files.readAllBytes(file.toPath()), nativeCharset());
    String content = stripComments(text);
    int i = 0;
    int n = content.length();
    while (i < n) {
      // nazwy przed "=" na poziomie 0
      int eq = content.indexOf('=', i);
      if (eq < 0) {
        break;
      }
      String names = content.substring(i, eq).trim();
      int j = eq + 1;
      while (j < n && Character.isWhitespace(content.charAt(j))) {
        j++;
      }
      String value;
      if (j < n && content.charAt(j) == '(') {
        int end = matchingParen(content, j);
        if (end < 0) {
          break; // niedomkniety nawias - reszta pliku nieczytelna
        }
        value = content.substring(j, end + 1);
        i = end + 1;
      } else {
        // wartosc bez nawiasow (IFILE = sciezka) - do konca linii
        int eol = content.indexOf('\n', j);
        if (eol < 0) {
          eol = n;
        }
        value = content.substring(j, eol).trim();
        i = eol;
      }
      if (names.equalsIgnoreCase("IFILE")) {
        if (depth < maxIncludeDepth) {
          File inc = new File(unquote(value));
          if (!inc.isAbsolute()) {
            inc = new File(file.getParentFile(), inc.getPath());
          }
          try {
            parse(inc, result, visited, depth + 1);
          } catch (IOException ex) {
            // brak dolaczanego pliku nie przekresla reszty listy
          }
        }
        continue;
      }
      String description = value.replaceAll("\\s+", " ");
      for (String name : names.split(",")) {
        name = name.trim();
        if (name.length() > 0) {
          // jak ojdbc (thin): przy powtorzonym aliasie (bez wzgledu na wielkosc liter) obowiazuje ostatni wpis;
          // miejsce na liscie zostaje z pierwszego wystapienia
          String existing = findKeyIgnoreCase(result, name);
          result.put(existing != null ? existing : name, description);
        }
      }
    }
  }

  private static String stripComments(String text) {
    StringBuilder sb = new StringBuilder(text.length());
    for (String line : text.split("\r\n|\r|\n", -1)) {
      int hash = line.indexOf('#');
      sb.append(hash >= 0 ? line.substring(0, hash) : line).append('\n');
    }
    return sb.toString();
  }

  private static int matchingParen(String s, int open) {
    int level = 0;
    for (int k = open; k < s.length(); k++) {
      char c = s.charAt(k);
      if (c == '(') {
        level++;
      } else if (c == ')') {
        level--;
        if (level == 0) {
          return k;
        }
      }
    }
    return -1;
  }

  private static String unquote(String s) {
    s = s.trim();
    if (s.length() >= 2 && (s.startsWith("\"") && s.endsWith("\"") || s.startsWith("'") && s.endsWith("'"))) {
      return s.substring(1, s.length() - 1);
    }
    return s;
  }

  private static boolean isBlank(String s) {
    return s == null || s.trim().length() == 0;
  }

  /** Kodowanie systemu (Windows: Cp1250) - sciezki IFILE moga miec polskie znaki; Java 18+ domyslnie ma UTF-8 */
  private static Charset nativeCharset() {
    String name = System.getProperty("native.encoding", System.getProperty("sun.jnu.encoding"));
    try {
      if (name != null && Charset.isSupported(name)) {
        return Charset.forName(name);
      }
    } catch (Exception ex) {
      // nieznana nazwa - nizej domyslne
    }
    return Charset.defaultCharset();
  }

  private static String findKeyIgnoreCase(Map<String, String> map, String key) {
    for (String k : map.keySet()) {
      if (k.equalsIgnoreCase(key)) {
        return k;
      }
    }
    return null;
  }

}

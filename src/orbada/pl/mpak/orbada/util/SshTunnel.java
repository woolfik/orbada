package pl.mpak.orbada.util;

import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.UIKeyboardInteractive;
import com.jcraft.jsch.UserInfo;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import pl.mpak.orbada.Consts;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;

/**
 * I26: tunel SSH do bazy (lokalne przekierowanie portu, JSch). Ustawienia leza we wlasnosciach uzytkownika
 * polaczenia (SCHEMAS.SCH_USER_PROPERTIES, klucze orbada.ssh.*), bez nowych kolumn. Przy laczeniu
 * ConnectionFactory zestawia tunel 127.0.0.1:wolny port -> host:port bazy (widziany z serwera SSH) i podmienia
 * w URL JDBC adres serwera bazy na lokalny koniec tunelu; OrbadaDatabase zamyka tunel przy rozlaczeniu.
 */
public final class SshTunnel {

  private final static StringManager stringManager = StringManagerFactory.getStringManager(Consts.class);

  public static final String prefix = "orbada.ssh.";
  public static final String keyEnabled = prefix + "enabled";
  public static final String keyHost = prefix + "host";
  public static final String keyPort = prefix + "port";
  public static final String keyUser = prefix + "user";
  public static final String keyAuth = prefix + "auth";
  public static final String keyPassword = prefix + "password";
  public static final String keyKeyFile = prefix + "key";
  public static final String keyPassphrase = prefix + "passphrase";
  public static final String keyTargetHost = prefix + "target_host";
  /** We wlasnosciach uzytkownika polaczonej bazy: URL sprzed podmiany (kopia polaczenia zestawia wlasny tunel) */
  public static final String keyOriginalUrl = prefix + "url";

  public static final int defaultPort = 22;
  private static final int connectTimeout = 15000;
  private static final String markHost = "\u0001H\u0001";
  private static final String markPort = "\u0001P\u0001";

  /** Ustawienia tunelu jednego polaczenia */
  public static final class Config {
    public boolean enabled;
    public String host = "";
    public int port = defaultPort;
    public String user = "";
    /** true - klucz prywatny, false - haslo */
    public boolean useKey;
    public String password = "";
    public String keyFile = "";
    public String passphrase = "";
    /** Serwer bazy widziany z serwera SSH (np. localhost); pusty - host z URL */
    public String targetHost = "";

    public static Config fromProperties(Properties p) {
      Config c = new Config();
      if (p == null) {
        return c;
      }
      c.enabled = "true".equalsIgnoreCase(p.getProperty(keyEnabled, "").trim());
      c.host = p.getProperty(keyHost, "").trim();
      try {
        c.port = Integer.parseInt(p.getProperty(keyPort, "").trim());
      } catch (NumberFormatException ex) {
        c.port = defaultPort;
      }
      c.user = p.getProperty(keyUser, "").trim();
      c.useKey = "key".equalsIgnoreCase(p.getProperty(keyAuth, "").trim());
      c.password = p.getProperty(keyPassword, "");
      c.keyFile = p.getProperty(keyKeyFile, "").trim();
      c.passphrase = p.getProperty(keyPassphrase, "");
      c.targetHost = p.getProperty(keyTargetHost, "").trim();
      return c;
    }

    public static Config fromText(String propertiesText) {
      return fromProperties(load(propertiesText));
    }

    /** Czy ustawienia sa puste (nic nie wpisano) - wtedy nie zapisujemy zadnego klucza orbada.ssh.* */
    public boolean isEmpty() {
      return !enabled && host.isEmpty() && user.isEmpty() && password.isEmpty() && keyFile.isEmpty()
        && passphrase.isEmpty() && targetHost.isEmpty() && port == defaultPort && !useKey;
    }

    /** Tekst wlasnosci uzytkownika: baseText bez kluczy orbada.ssh.* i z ustawieniami tunelu na koncu */
    public String toText(String baseText) {
      StringBuilder sb = new StringBuilder(stripText(baseText));
      if (isEmpty()) {
        return sb.toString();
      }
      append(sb, keyEnabled, enabled ? "true" : "false");
      append(sb, keyHost, host);
      append(sb, keyPort, String.valueOf(port));
      append(sb, keyUser, user);
      append(sb, keyAuth, useKey ? "key" : "password");
      if (!password.isEmpty()) {
        append(sb, keyPassword, password);
      }
      if (!keyFile.isEmpty()) {
        append(sb, keyKeyFile, keyFile);
      }
      if (!passphrase.isEmpty()) {
        append(sb, keyPassphrase, passphrase);
      }
      if (!targetHost.isEmpty()) {
        append(sb, keyTargetHost, targetHost);
      }
      return sb.toString();
    }

    /** Opis bledu ustawien albo null */
    public String validate() {
      if (!enabled) {
        return null;
      }
      if (host.isEmpty()) {
        return stringManager.getString("SshTunnel-need-host");
      }
      if (user.isEmpty()) {
        return stringManager.getString("SshTunnel-need-user");
      }
      if (port <= 0 || port > 65535) {
        return stringManager.getString("SshTunnel-bad-port");
      }
      if (useKey && !keyFile.isEmpty() && !new File(keyFile).isFile()) {
        return String.format(stringManager.getString("SshTunnel-no-key-file"), keyFile);
      }
      return null;
    }
  }

  /** Pytania do uzytkownika (okna w Orbadzie, w testach odpowiedzi stale) */
  public interface Prompter {
    /** Tak/Nie */
    boolean confirm(String title, String message);
    /** Haslo albo null - anulowano */
    String secret(String title, String message);
  }

  /** Serwer bazy z URL JDBC i URL do podmiany na lokalny koniec tunelu */
  public static final class Endpoint {
    public final String host;
    public final int port;
    private final String template;

    Endpoint(String host, int port, String template) {
      this.host = host;
      this.port = port;
      this.template = template;
    }

    /** URL JDBC z serwerem bazy zastapionym przez 127.0.0.1:localPort */
    public String rewrite(int localPort) {
      return template.replace(markHost, "127.0.0.1").replace(markPort, String.valueOf(localPort));
    }
  }

  // ------------------------------------------------------------------------------------------- tekst wlasnosci

  public static Properties load(String text) {
    Properties p = new Properties();
    if (text != null) {
      try {
        p.load(new java.io.StringReader(text));
      } catch (IOException ex) {
        // StringReader nie rzuca
      }
    }
    return p;
  }

  /** Tekst wlasnosci bez linii orbada.ssh.* (pozostale linie bez zmian, bez pustych linii na koncu) */
  public static String stripText(String text) {
    if (text == null) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    for (String line : text.replace("\r\n", "\n").split("\n", -1)) {
      String t = line.trim();
      if (t.startsWith(prefix)) {
        continue;
      }
      sb.append(line).append('\n');
    }
    String s = sb.toString();
    while (s.endsWith("\n")) {
      s = s.substring(0, s.length() - 1);
    }
    return s;
  }

  private static void append(StringBuilder sb, String key, String value) {
    if (sb.length() > 0) {
      sb.append('\n');
    }
    sb.append(key).append('=').append(escape(value));
  }

  /** Wartosc w formacie java.util.Properties (sciezki Windows, polskie znaki, spacje na poczatku) */
  static String escape(String value) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c == '\\') {
        sb.append("\\\\");
      } else if (c == '\n') {
        sb.append("\\n");
      } else if (c == '\r') {
        sb.append("\\r");
      } else if (c == '\t') {
        sb.append("\\t");
      } else if (c == ' ' && i == 0) {
        sb.append("\\ ");
      } else if (c < 0x20 || c > 0x7e) {
        sb.append(String.format("\\u%04x", (int)c));
      } else {
        sb.append(c);
      }
    }
    return sb.toString();
  }

  // ------------------------------------------------------------------------------------------- URL

  private static final Pattern descHost = Pattern.compile("(?i)(\\(\\s*HOST\\s*=\\s*)([^)\\s]+)(\\s*\\))");
  private static final Pattern descPort = Pattern.compile("(?i)(\\(\\s*PORT\\s*=\\s*)(\\d+)(\\s*\\))");
  private static final Pattern oracleThin = Pattern.compile("(?i)^(jdbc:oracle:thin:[^@]*@)(.*)$", Pattern.DOTALL);
  private static final Pattern oracleAlias = Pattern.compile("^[A-Za-z0-9_.$#-]+$");
  /** host (nazwa, IPv4 albo [IPv6]) i opcjonalny port */
  private static final Pattern hostPort = Pattern.compile("^(\\[[^\\]]+\\]|[A-Za-z0-9._-]+)(?::(\\d+))?");

  /**
   * Serwer bazy z URL JDBC: //host[:port] (PostgreSQL, MySQL, SQL Server, Firebird...), Oracle @//host:port/usluga,
   * @host:port:SID, deskryptor (HOST=..)(PORT=..), alias TNS (z tnsnames.ora wskazanego we wlasnosciach polaczenia
   * albo wykrytego jak przy laczeniu; URL zamieniany na deskryptor).
   * @throws SQLException URL bez serwera (plik, baza w pamieci) albo deskryptor z kilkoma roznymi adresami
   */
  public static Endpoint endpoint(String url, Properties jdbcProperties) throws SQLException {
    String u = url == null ? "" : url.trim();
    Matcher ora = oracleThin.matcher(u);
    if (ora.matches()) {
      String head = ora.group(1);
      String rest = ora.group(2).trim();
      if (rest.startsWith("(")) {
        return descriptorEndpoint(head, rest, "");
      }
      if (oracleAlias.matcher(rest).matches() && !rest.contains(":")) {
        String desc = resolveAlias(rest, jdbcProperties);
        if (desc == null) {
          throw new SQLException(String.format(stringManager.getString("SshTunnel-alias-not-found"), rest));
        }
        return descriptorEndpoint(head, desc, "");
      }
      // EZConnect: [//]host[:port][/usluga], host:port:SID, EZConnect Plus z protokolem (tcp:// / tcps://)
      int start = head.length();
      while (start < u.length() && Character.isWhitespace(u.charAt(start))) {
        start++;
      }
      Matcher proto = Pattern.compile("^[A-Za-z]+://").matcher(u.substring(start));
      if (proto.find()) {
        start += proto.end();
      } else if (u.startsWith("//", start)) {
        start += 2;
      }
      return hostPortEndpoint(u, start, 1521);
    }
    if (u.contains("(") && descHost.matcher(u).find()) {
      int i = u.indexOf('(');
      return descriptorEndpoint(u.substring(0, i), u.substring(i), "");
    }
    int ds = u.indexOf("//");
    if (u.toLowerCase(Locale.ROOT).startsWith("jdbc:") && ds > 0) {
      return hostPortEndpoint(u, ds + 2, defaultDbPort(u));
    }
    throw new SQLException(stringManager.getString("SshTunnel-no-server-in-url"));
  }

  private static Endpoint hostPortEndpoint(String url, int start, int defaultPort) throws SQLException {
    Matcher m = hostPort.matcher(url.substring(start));
    if (!m.find() || m.group(1).isEmpty()) {
      throw new SQLException(stringManager.getString("SshTunnel-no-server-in-url"));
    }
    String host = m.group(1);
    int port;
    if (m.group(2) != null) {
      port = Integer.parseInt(m.group(2));
    } else if (defaultPort > 0) {
      port = defaultPort;
    } else {
      throw new SQLException(stringManager.getString("SshTunnel-no-port-in-url"));
    }
    String template = url.substring(0, start) + markHost + ":" + markPort + url.substring(start + m.end());
    if (host.startsWith("[") && host.endsWith("]")) {
      host = host.substring(1, host.length() - 1);
    }
    return new Endpoint(host, port, template);
  }

  private static Endpoint descriptorEndpoint(String head, String desc, String tail) throws SQLException {
    List<String> hosts = new ArrayList<String>();
    Matcher h = descHost.matcher(desc);
    while (h.find()) {
      hosts.add(h.group(2));
    }
    List<String> ports = new ArrayList<String>();
    Matcher p = descPort.matcher(desc);
    while (p.find()) {
      ports.add(p.group(2));
    }
    if (hosts.isEmpty()) {
      throw new SQLException(stringManager.getString("SshTunnel-no-server-in-url"));
    }
    for (String x : hosts) {
      if (!x.equalsIgnoreCase(hosts.get(0))) {
        throw new SQLException(stringManager.getString("SshTunnel-many-addresses"));
      }
    }
    for (String x : ports) {
      if (!x.equals(ports.get(0))) {
        throw new SQLException(stringManager.getString("SshTunnel-many-addresses"));
      }
    }
    if (!ports.isEmpty() && ports.size() != hosts.size()) {
      // czesc adresow bez PORT (= 1521), czesc z innym portem - rozne adresy
      throw new SQLException(stringManager.getString("SshTunnel-many-addresses"));
    }
    int port = ports.isEmpty() ? 1521 : Integer.parseInt(ports.get(0));
    String t = descHost.matcher(desc).replaceAll("$1" + Matcher.quoteReplacement(markHost) + "$3");
    if (ports.isEmpty()) {
      t = descHost.matcher(t).replaceAll("$0(PORT=" + Matcher.quoteReplacement(markPort) + ")");
    } else {
      t = descPort.matcher(t).replaceAll("$1" + Matcher.quoteReplacement(markPort) + "$3");
    }
    return new Endpoint(hosts.get(0), port, head + t + tail);
  }

  private static String resolveAlias(String alias, Properties jdbcProperties) {
    try {
      File dir = TnsNames.findTnsAdmin(jdbcProperties == null ? new Properties() : jdbcProperties);
      if (dir == null) {
        return null;
      }
      String desc = null;
      for (Map.Entry<String, String> e : TnsNames.parse(new File(dir, "tnsnames.ora")).entrySet()) {
        for (String name : e.getKey().split(",")) {
          if (name.trim().equalsIgnoreCase(alias)) {
            desc = e.getValue(); // powtorzony alias - ostatni wpis, jak w ojdbc
          }
        }
      }
      return desc;
    } catch (IOException ex) {
      return null;
    }
  }

  /** Domyslny port serwera, gdy URL go nie podaje; 0 - nieznany */
  static int defaultDbPort(String url) {
    String u = url.toLowerCase(Locale.ROOT);
    if (u.startsWith("jdbc:postgresql:")) return 5432;
    if (u.startsWith("jdbc:mysql:") || u.startsWith("jdbc:mariadb:")) return 3306;
    if (u.startsWith("jdbc:sqlserver:") || u.startsWith("jdbc:jtds:")) return 1433;
    if (u.startsWith("jdbc:firebirdsql:") || u.startsWith("jdbc:firebird:")) return 3050;
    if (u.startsWith("jdbc:oracle:")) return 1521;
    if (u.startsWith("jdbc:db2:")) return 50000;
    if (u.startsWith("jdbc:derby:")) return 1527;
    if (u.startsWith("jdbc:h2:tcp:")) return 9092;
    if (u.startsWith("jdbc:hsqldb:hsql:")) return 9001;
    return 0;
  }

  // ------------------------------------------------------------------------------------------- tunel

  private final Session session;
  private final int localPort;

  private SshTunnel(Session session, int localPort) {
    this.session = session;
    this.localPort = localPort;
  }

  public int getLocalPort() {
    return localPort;
  }

  public boolean isConnected() {
    return session.isConnected();
  }

  public String getServerVersion() {
    return session.getServerVersion();
  }

  public void close() {
    session.disconnect();
  }

  /**
   * Zestawia tunel 127.0.0.1:(wolny port) -> targetHost:targetPort przez serwer SSH.
   * @param knownHosts plik znanych kluczy serwerow (tworzony); nowy klucz - pytanie z odciskiem, zmieniony - blad
   * @param targetPort 0 - samo polaczenie SSH bez przekierowania (sprawdzenie ustawien)
   */
  public static SshTunnel open(Config c, String targetHost, int targetPort, File knownHosts, Prompter prompter) throws SQLException {
    String err = c.validate();
    if (err != null) {
      throw new SQLException(err);
    }
    final String where = c.host + (c.port == defaultPort ? "" : ":" + c.port);
    Session session = null;
    try {
      JSch jsch = new JSch();
      if (knownHosts != null) {
        File parent = knownHosts.getAbsoluteFile().getParentFile();
        if (parent != null) {
          parent.mkdirs();
        }
        if (!knownHosts.exists()) {
          knownHosts.createNewFile();
        }
        jsch.setKnownHosts(knownHosts.getAbsolutePath());
      }
      jsch.setHostKeyRepository(new PromptingRepository(jsch, jsch.getHostKeyRepository(), prompter, knownHosts));
      if (c.useKey) {
        List<File> keys = new ArrayList<File>();
        if (!c.keyFile.isEmpty()) {
          keys.add(new File(c.keyFile));
        } else {
          File ssh = new File(System.getProperty("user.home"), ".ssh");
          for (String n : new String[] {"id_ed25519", "id_ecdsa", "id_rsa"}) {
            if (new File(ssh, n).isFile()) {
              keys.add(new File(ssh, n));
            }
          }
          if (keys.isEmpty()) {
            throw new SQLException(stringManager.getString("SshTunnel-no-default-key"));
          }
        }
        for (File k : keys) {
          if (c.passphrase.isEmpty()) {
            jsch.addIdentity(k.getAbsolutePath());
          } else {
            jsch.addIdentity(k.getAbsolutePath(), c.passphrase.getBytes(StandardCharsets.UTF_8));
          }
        }
      }
      session = jsch.getSession(c.user, c.host, c.port);
      session.setConfig("StrictHostKeyChecking", "yes");
      session.setConfig("PreferredAuthentications", c.useKey ? "publickey" : "password,keyboard-interactive");
      // haslo podaje Ui (najpierw zapisane, po odrzuceniu - pytanie), nie session.setPassword: inaczej zle haslo
      // poszloby dwa razy
      session.setUserInfo(new Ui(c, prompter, c.user + "@" + where));
      session.setServerAliveInterval(30000);
      session.setServerAliveCountMax(4);
      session.connect(connectTimeout);
      int local = 0;
      if (targetPort > 0) {
        local = session.setPortForwardingL("127.0.0.1", 0, targetHost, targetPort);
      }
      return new SshTunnel(session, local);
    } catch (JSchException ex) {
      if (session != null) {
        session.disconnect();
      }
      throw new SQLException(message(ex, where, c.user + "@" + where, knownHosts), ex);
    } catch (IOException ex) {
      if (session != null) {
        session.disconnect();
      }
      throw new SQLException(String.format(stringManager.getString("SshTunnel-error"), where, ex.getMessage()), ex);
    }
  }

  /** Opis bledu JSch po polsku/angielsku z i18n */
  static String message(JSchException ex, String where, String who, File knownHosts) {
    String m = ex.getMessage() == null ? "" : ex.getMessage();
    Throwable cause = ex.getCause();
    if (m.startsWith("HostKey has been changed")) {
      return String.format(stringManager.getString("SshTunnel-hostkey-changed"), where, knownHosts == null ? "" : knownHosts.getAbsolutePath());
    }
    if (m.startsWith("reject HostKey")) {
      return String.format(stringManager.getString("SshTunnel-hostkey-rejected"), where);
    }
    if (m.startsWith("Auth fail") || m.startsWith("Auth cancel")) {
      return String.format(stringManager.getString("SshTunnel-auth-failed"), who);
    }
    if (m.startsWith("invalid privatekey") || m.contains("Invalid PEM")) {
      return String.format(stringManager.getString("SshTunnel-bad-key"), m);
    }
    if (m.startsWith("PortForwardingL")) {
      return String.format(stringManager.getString("SshTunnel-forward-failed"), where, m);
    }
    if (cause instanceof java.net.UnknownHostException) {
      return String.format(stringManager.getString("SshTunnel-unknown-host"), where);
    }
    if (cause instanceof java.net.ConnectException || cause instanceof java.net.SocketTimeoutException || m.contains("timeout")) {
      return String.format(stringManager.getString("SshTunnel-no-connect"), where, cause != null && cause.getMessage() != null ? cause.getMessage() : m);
    }
    return String.format(stringManager.getString("SshTunnel-error"), where, m);
  }

  /** Hasla z ustawien, a gdy ich brak albo okazaly sie zle - pytanie (Prompter) */
  private static final class Ui implements UserInfo, UIKeyboardInteractive {
    private final Config c;
    private final Prompter prompter;
    private final String who;
    private String password;
    private String passphrase;
    private boolean storedPasswordUsed;
    private boolean storedPassphraseUsed;

    Ui(Config c, Prompter prompter, String who) {
      this.c = c;
      this.prompter = prompter;
      this.who = who;
    }

    @Override
    public String getPassphrase() {
      return passphrase;
    }

    @Override
    public String getPassword() {
      return password;
    }

    @Override
    public boolean promptPassword(String message) {
      if (!storedPasswordUsed && !c.password.isEmpty()) {
        storedPasswordUsed = true;
        password = c.password;
        return true;
      }
      password = ask(String.format(stringManager.getString("SshTunnel-ask-password"), who));
      return password != null;
    }

    @Override
    public boolean promptPassphrase(String message) {
      if (!storedPassphraseUsed && !c.passphrase.isEmpty()) {
        storedPassphraseUsed = true;
        passphrase = c.passphrase;
        return true;
      }
      passphrase = ask(String.format(stringManager.getString("SshTunnel-ask-passphrase"), c.keyFile.isEmpty() ? "~/.ssh" : c.keyFile));
      return passphrase != null;
    }

    @Override
    public boolean promptYesNo(String message) {
      return false;
    }

    @Override
    public void showMessage(String message) {
    }

    @Override
    public String[] promptKeyboardInteractive(String destination, String name, String instruction, String[] prompt, boolean[] echo) {
      String[] result = new String[prompt.length];
      for (int i = 0; i < prompt.length; i++) {
        if (prompt.length == 1 && !echo[i] && !storedPasswordUsed && !c.password.isEmpty()) {
          storedPasswordUsed = true;
          result[i] = c.password;
        } else {
          result[i] = ask(who + ": " + prompt[i].trim());
          if (result[i] == null) {
            return null;
          }
        }
      }
      return result;
    }

    private String ask(String message) {
      return prompter == null ? null : prompter.secret(stringManager.getString("SshTunnel-title"), message);
    }
  }

  /** Znane klucze serwerow: nowy - pytanie z odciskiem SHA256 i zapis do pliku, zmieniony - odmowa */
  private static final class PromptingRepository implements HostKeyRepository {
    private final JSch jsch;
    private final HostKeyRepository known;
    private final Prompter prompter;
    private final File file;

    PromptingRepository(JSch jsch, HostKeyRepository known, Prompter prompter, File file) {
      this.jsch = jsch;
      this.known = known;
      this.prompter = prompter;
      this.file = file;
    }

    @Override
    public int check(String host, byte[] key) {
      int r = known.check(host, key);
      if (r != NOT_INCLUDED || prompter == null) {
        return r;
      }
      try {
        HostKey hk = new HostKey(host, key);
        String msg = String.format(stringManager.getString("SshTunnel-new-hostkey"), host, hk.getType(), hk.getFingerPrint(jsch),
          file == null ? "" : file.getAbsolutePath());
        if (prompter.confirm(stringManager.getString("SshTunnel-title"), msg)) {
          known.add(hk, null);
          return OK;
        }
      } catch (JSchException ex) {
        // nieznany typ klucza - jak odmowa
      }
      return NOT_INCLUDED;
    }

    @Override
    public void add(HostKey hostkey, UserInfo ui) {
      known.add(hostkey, null);
    }

    @Override
    public void remove(String host, String type) {
      known.remove(host, type);
    }

    @Override
    public void remove(String host, String type, byte[] key) {
      known.remove(host, type, key);
    }

    @Override
    public String getKnownHostsRepositoryID() {
      return known.getKnownHostsRepositoryID();
    }

    @Override
    public HostKey[] getHostKey() {
      return known.getHostKey();
    }

    @Override
    public HostKey[] getHostKey(String host, String type) {
      return known.getHostKey(host, type);
    }
  }
}

/*
 * To change this template, choose Tools | Templates
 * and open the template in the editor.
 */

package pl.mpak.orbada.db;

import java.io.File;
import java.net.MalformedURLException;
import java.util.HashMap;
import java.util.StringTokenizer;
import org.apache.log4j.Logger;
import pl.mpak.util.StringUtil;

/**
 *
 * @author akaluza
 */
public class DriverClassLoaderManager {

  private static HashMap<String, DriverClassLoader> driverMap = new HashMap<String, DriverClassLoader>();

  public static java.sql.Driver getDriver(String source, String extraLibs, String className) throws MalformedURLException, ClassNotFoundException, InstantiationException, IllegalAccessException {
    source = forRuntime(source);
    if (!StringUtil.isEmpty(source) && new File(source).exists()) {
      // F15: klucz z bibliotekami dodatkowymi - "Oracle" (ojdbc11 + orai18n, xdb, xmlparserv2) i "Oracle (ojdbc11)"
      // (sam ojdbc11) dziela plik sterownika, ale nie loader; biblioteki dodaje sie tylko przy tworzeniu loadera
      String key = StringUtil.isEmpty(extraLibs) ? source : source + "|" + extraLibs;
      DriverClassLoader dcl = driverMap.get(key);
      if (dcl == null) {
        dcl = new DriverClassLoader(source);
        if (!StringUtil.isEmpty(extraLibs)) {
          StringTokenizer st = new StringTokenizer(extraLibs, ";");
          while (st.hasMoreTokens()) {
            File lib = new File(st.nextToken());
            if (lib.exists()) {
              dcl.addURL(lib.toURI().toURL());
            }
          }
        }
        driverMap.put(key, dcl);
      }
      return dcl.getDriver(className);
    }
    else {
      return (java.sql.Driver)Class.forName(className).newInstance();
    }
  }

  /**
   * ORBADA: ojdbc11.jar ma klasy Javy 11 - na starszej Javie ("class file version 55.0") ten sam sterownik
   * w wersji dla Javy 8 (ojdbc8.jar w tym samym katalogu). Wpisy w DRIVERS zostaja bez zmian.
   */
  static String forRuntime(String source) {
    if (StringUtil.isEmpty(source) || javaVersion() >= 11) {
      return source;
    }
    File file = new File(source);
    if (!"ojdbc11.jar".equalsIgnoreCase(file.getName())) {
      return source;
    }
    File java8 = new File(file.getParentFile(), "ojdbc8.jar");
    if (!java8.exists()) {
      Logger.getLogger("orbada").warn("Java " + System.getProperty("java.version") + ": ojdbc11.jar requires Java 11+, missing " + java8.getPath());
      return source;
    }
    return java8.getPath();
  }

  /** Glowny numer wersji Javy: "1.8" -> 8, "11" -> 11; nieczytelny -> 8 */
  static int javaVersion() {
    String v = System.getProperty("java.specification.version", "1.8");
    if (v.startsWith("1.")) {
      v = v.substring(2);
    }
    int dot = v.indexOf('.');
    try {
      return Integer.parseInt(dot < 0 ? v : v.substring(0, dot));
    } catch (NumberFormatException ex) {
      return 8;
    }
  }

  public static void reset() {
    driverMap.clear();
  }

}

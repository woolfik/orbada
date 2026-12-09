# Budowanie Orbady ze zrodel (src\) przy uzyciu samego JDK - bez Anta/Mavena.
#
# Wynik: build\orbada\ - kompletna, uruchamialna dystrybucja (kopia dist-1.2.6\orbada
# z podmienionymi JAR-ami zbudowanymi ze zrodel).
#
# Uzycie:
#   .\build.ps1            # pelne budowanie
#   .\build.ps1 -Run       # zbuduj i uruchom
#   .\build.ps1 -BezJre    # bez wlasnej Javy w build\orbada\jre (szybciej; Orbada uruchomi Jave z PATH)
#   .\build.ps1 -Jdk <dir> # inny JDK do budowania
#
# JDK: -Jdk, domyslnie OpenJDK Eclipse Temurin 27 w ~\.jdks\temurin-27.0.1 (z niego jlink robi jre\ w paczce -
# licencja GPLv2 + Classpath Exception); gdy go nie ma - JAVA_HOME, a potem java z PATH.
param(
  [switch]$Run,
  [switch]$BezJre,
  [string]$Jdk = "",
  [string]$Release = "8"
)

$ErrorActionPreference = "Stop"
$root  = $PSScriptRoot
$src   = Join-Path $root "src"
$dist  = Join-Path $root "dist-1.2.6\orbada"
$work  = Join-Path $root "build\tmp"
$out   = Join-Path $root "build\orbada"

# Moduly, ktore nie trafiaja do dystrybucji (drink-master to osobny dodatek "drinks-pl")
$skipModules = @("drink-master")
# Pliki zrodlowe wylaczone z kompilacji (test JUnit biblioteki json)
$skipSources = @("json\org\json\Test.java")

# Gdzie laduje JAR danego modulu w dystrybucji
function Get-JarTarget([string]$module) {
  switch ($module) {
    "startup"            { "startup.jar" }
    "orbada"             { "Orbada.jar" }
    "json"               { "lib\json.jar" }
    "orbada-plugins"     { "lib\orbada-plugins.jar" }
    "orbada-db-objects"  { "lib\orbada-db-objects.jar" }
    "orbada-reports-db"  { "lib\orbada-reports-db.jar" }
    # biblioteki autora przeniesione ze zrodel z JAR-ow do src\ (ROADMAP T3)
    { $_ -like "pl.mpak.*" } { "lib\$module.jar" }
    default              { "plugins\$module.jar" }
  }
}

# Narzedzia JDK: -Jdk, Temurin 27 z ~\.jdks, JAVA_HOME, a jesli brak - java.home z "java" na PATH
# (shim Oracle ma tylko java/javac, bez jar)
$temurin = Join-Path $env:USERPROFILE ".jdks\temurin-27.0.1"
$jdk = if ($Jdk) { $Jdk } elseif (Test-Path (Join-Path $temurin "bin\javac.exe")) { $temurin } else { $env:JAVA_HOME }
if (-not $jdk) {
  $ErrorActionPreference = "Continue"
  $jdk = (java -XshowSettings:properties -version 2>&1 | ForEach-Object { "$_" } |
    Where-Object { $_ -match "^\s*java\.home\s*=" }) -replace "^\s*java\.home\s*=\s*", ""
  $ErrorActionPreference = "Stop"
}
$javac = Join-Path $jdk "bin\javac.exe"
$jar   = Join-Path $jdk "bin\jar.exe"
$java  = Join-Path $jdk "bin\java.exe"
if (-not (Test-Path $jar)) { throw "Nie znaleziono JDK (jar.exe) w '$jdk' - podaj -Jdk <katalog> (domyslnie $temurin) albo ustaw JAVA_HOME" }
$jdkRelease = Join-Path $jdk "release"
$jdkVendor = if (Test-Path $jdkRelease) {
  ((Get-Content $jdkRelease | Where-Object { $_ -match '^IMPLEMENTOR_VERSION=|^IMPLEMENTOR=' } | Select-Object -Last 1) -replace '^[^=]*="?|"$', '')
} else { "" }
Write-Host "== JDK: $jdk $jdkVendor"

function Invoke-Tool([string]$exe, [string[]]$toolArgs) {
  # javac pisze uwagi na stderr - w PowerShell 5.1 przy "Stop" bylyby traktowane jak blad
  $ErrorActionPreference = "Continue"
  & $exe @toolArgs 2>&1 | ForEach-Object { "$_" }
  if ($LASTEXITCODE -ne 0) { throw "$exe zakonczyl sie bledem ($LASTEXITCODE)" }
}

Write-Host "== Przygotowanie katalogow"
# Uruchomiona Orbada trzyma pliki z build\orbada (JAR-y) - sprawdzamy przed usuwaniem czegokolwiek, inaczej build
# kasowalby czesc plikow i przerywal sie na pierwszym zajetym (polowiczna dystrybucja)
if (Test-Path $out) {
  foreach ($f in Get-ChildItem -Recurse -File $out) {
    try {
      [System.IO.File]::Open($f.FullName, 'Open', 'ReadWrite', 'None').Close()
    } catch {
      throw "Plik $($f.FullName) jest uzywany - zamknij Orbade uruchomiona z build\orbada i zbuduj ponownie"
    }
  }
}
if (Test-Path $work) { Remove-Item -Recurse -Force $work }
# Czyscimy zawartosc, nie sam katalog - bywa otwarty w Eksploratorze/terminalu i wtedy Remove-Item go nie usunie
if (Test-Path $out)  { Get-ChildItem -Force $out | Remove-Item -Recurse -Force }
New-Item -ItemType Directory -Force $out | Out-Null
New-Item -ItemType Directory -Force "$work\all" | Out-Null

$modules = Get-ChildItem -Directory $src | Where-Object { $skipModules -notcontains $_.Name }

# Plik z Maven Central w _pobrane\ (pobierany raz), sprawdzany przypieta suma SHA-256. Central publikuje dla tych
# artefaktow tylko SHA-1 - suma SHA-256 policzona z pliku zgodnego z SHA-1 z Central przy dodawaniu wpisu
$pobrane = Join-Path $root "_pobrane"
function Get-Pobrany($d) {
  $lokalny = Join-Path $pobrane (Split-Path -Leaf $d.Url)
  if (-not (Test-Path $lokalny)) {
    Write-Host "== Pobieranie $($d.Url)"
    New-Item -ItemType Directory -Force $pobrane | Out-Null
    Invoke-WebRequest -UseBasicParsing -Uri $d.Url -OutFile "$lokalny.part"
    Move-Item -Force "$lokalny.part" $lokalny
  }
  if ((Get-FileHash -Algorithm SHA256 $lokalny).Hash -ne $d.Sha256) {
    Remove-Item -Force $lokalny
    throw "Zla suma SHA-256 pliku $lokalny - usuniety, uruchom build ponownie"
  }
  $lokalny
}

# Zamienniki starych bibliotek z 1.2.6 (T7) - to samo API (te same pakiety), bez znanych podatnosci; stary JAR
# znika z dystrybucji, a startup.jar usuwa go takze z instalacji nadpisanej nowa wersja (Main.fileToDelete)
$zamienniki = @(
  # log4j 1.2.15 (CVE-2019-17571, CVE-2022-23302/23305/23307) -> reload4j, kontynuacja log4j 1.2 przez autora log4j
  @{ Url = "https://repo1.maven.org/maven2/ch/qos/reload4j/reload4j/1.2.27/reload4j-1.2.27.jar"
     Sha256 = "1caff35eed8ae949034b8723543b34c96e1785041d1096ab8dfc3b43fd63503d"; Zastepuje = "lib\log4j-1.2.15.jar" }
  # BeanShell 2.0b4 (CVE-2016-2510) -> 2.0b6 z poprawka
  @{ Url = "https://repo1.maven.org/maven2/org/apache-extras/beanshell/bsh/2.0b6/bsh-2.0b6.jar"
     Sha256 = "a17955976070c0573235ee662f2794a78082758b61accffce8d3f8aedcd91047"; Zastepuje = "lib\bsh-2.0b4.jar" }
  # iText 2.1.3 (2008) -> OpenPDF 1.3, fork iText 2.1.7 z pakietem com.lowagie (eksport do PDF), Java 8
  @{ Url = "https://repo1.maven.org/maven2/com/github/librepdf/openpdf/1.3.43/openpdf-1.3.43.jar"
     Sha256 = "fbee3e47ee897e81d4459b26f34d9870155c1a63d8885460a6dab440ebde416f"; Zastepuje = "lib\iText-2.1.3.jar" }
  # Apache POI 3.x (2010, m.in. CVE-2014-3529/3574, CVE-2017-5644, CVE-2019-12415) -> 5.5.1 (ostatnia linia
  # dla Javy 8; POI 6 wymaga Javy 17). Inne API komorek - ExportToExcel i ExcelRowSource przepisane
  @{ Url = "https://repo1.maven.org/maven2/org/apache/poi/poi/5.5.1/poi-5.5.1.jar"
     Sha256 = "6c52e876ca75775a11b56e4b36a7541f682827f56406725fcd87560b792ee3d8"; Zastepuje = "lib\poi.jar" }
  @{ Url = "https://repo1.maven.org/maven2/org/apache/poi/poi-ooxml/5.5.1/poi-ooxml-5.5.1.jar"
     Sha256 = "bd7be2fdfe3fd2c1684fa813351c2798fd636b44f6236e0674500d4f8ff1c2f9"; Zastepuje = "lib\poi-ooxml.jar" }
  @{ Url = "https://repo1.maven.org/maven2/org/apache/poi/poi-ooxml-lite/5.5.1/poi-ooxml-lite-5.5.1.jar"
     Sha256 = "e6e37adeb6d6ee8b40ec491ad955d934d8f99827ab050f105b18286e59b1d9e7"; Zastepuje = "lib\poi-ooxml-schemas.jar" }
  @{ Url = "https://repo1.maven.org/maven2/org/apache/xmlbeans/xmlbeans/5.3.0/xmlbeans-5.3.0.jar"
     Sha256 = "6cc69da3b4d35b83c5e477cd4daba204e44109833e34af2b9a8a2c8788289917"; Zastepuje = "lib\xmlbeans.jar" }
)
foreach ($z in $zamienniki) { $z.Lokalny = Get-Pobrany $z }
# Usuwane bez zamiennika: dom4j 1.6 (CVE-2018-1000632, CVE-2020-10683) - uzywal go tylko POI 3.x
$usuwane = @("lib\dom4j.jar")
$zastapione = @($zamienniki | ForEach-Object { (Join-Path $dist $_.Zastepuje) }) +
  @($usuwane | ForEach-Object { (Join-Path $dist $_) })

# Nowe biblioteki Orbady (potrzebne przy kompilacji i w lib\ dystrybucji; startup.jar dodaje lib\ do classpath)
$noweBiblioteki = @(
  # I26: tunel SSH - JSch (fork mwiede, utrzymywany; BSD), Java 8+, klucze ed25519 od Javy 15 (Java w paczce: 27)
  @{ Url = "https://repo1.maven.org/maven2/com/github/mwiede/jsch/2.28.8/jsch-2.28.8.jar"
     Sha256 = "2afca1357d816028f2ac33f22407d2488a68406682973949cebb1b8ea6688a8b"; Plik = "lib\jsch.jar" }
  # T7: zaleznosci POI 5.5.1 (wersje z pom POI; opcjonalne - podpisy, PDF/SVG - pominiete)
  @{ Url = "https://repo1.maven.org/maven2/commons-io/commons-io/2.21.0/commons-io-2.21.0.jar"
     Sha256 = "7d643a2afea8b058b762aa6fb90e5b256f6c729739f8b3784c3370ddc609e88d"; Plik = "lib\commons-io-2.21.0.jar" }
  @{ Url = "https://repo1.maven.org/maven2/commons-codec/commons-codec/1.20.0/commons-codec-1.20.0.jar"
     Sha256 = "6af66595f9f6a7bb58ce66518d6888d40b547c366d2262f06676eee19528ff66"; Plik = "lib\commons-codec-1.20.0.jar" }
  @{ Url = "https://repo1.maven.org/maven2/org/apache/commons/commons-collections4/4.5.0/commons-collections4-4.5.0.jar"
     Sha256 = "00f93263c267be201b8ae521b44a7137271b16688435340bf629db1bac0a5845"; Plik = "lib\commons-collections4-4.5.0.jar" }
  @{ Url = "https://repo1.maven.org/maven2/org/apache/commons/commons-math3/3.6.1/commons-math3-3.6.1.jar"
     Sha256 = "1e56d7b058d28b65abd256b8458e3885b674c1d588fa43cd7d1cbb9c7ef2b308"; Plik = "lib\commons-math3-3.6.1.jar" }
  @{ Url = "https://repo1.maven.org/maven2/org/apache/commons/commons-compress/1.28.0/commons-compress-1.28.0.jar"
     Sha256 = "e1522945218456f3649a39bc4afd70ce4bd466221519dba7d378f2141a4642ca"; Plik = "lib\commons-compress-1.28.0.jar" }
  @{ Url = "https://repo1.maven.org/maven2/com/zaxxer/SparseBitSet/1.3/SparseBitSet-1.3.jar"
     Sha256 = "f76b85adb0c00721ae267b7cfde4da7f71d3121cc2160c9fc00c0c89f8c53c8a"; Plik = "lib\SparseBitSet-1.3.jar" }
  @{ Url = "https://repo1.maven.org/maven2/com/github/virtuald/curvesapi/1.08/curvesapi-1.08.jar"
     Sha256 = "ad95b08b8bbf9d7d17e5e00814898fa23324f32bc5b62f1a37801e6a56ce0079"; Plik = "lib\curvesapi-1.08.jar" }
  # log4j-api 2 bez implementacji: komunikaty POI wylaczone (log4j 1.2 Orbady to osobny reload4j)
  @{ Url = "https://repo1.maven.org/maven2/org/apache/logging/log4j/log4j-api/2.24.3/log4j-api-2.24.3.jar"
     Sha256 = "5b4a0a0cd0e751ded431c162442bdbdd53328d1f8bb2bae5fc1bbeee0f66d80f"; Plik = "lib\log4j-api-2.24.3.jar" }
)
foreach ($b in $noweBiblioteki) { $b.Lokalny = Get-Pobrany $b }

# Classpath: biblioteki zewnetrzne i pl.mpak.* z oryginalnej dystrybucji - bez JAR-ow Orbady i bibliotek budowanych ze zrodel
$libJars = @(Get-ChildItem -Recurse -Filter *.jar "$dist\lib", "$dist\jdbc", "$dist\tools" |
  Where-Object { $_.Name -notlike "orbada-*.jar" -and ($modules.Name -notcontains $_.BaseName) -and
                 ($zastapione -notcontains $_.FullName) } | ForEach-Object { $_.FullName }) +
  @($zamienniki | ForEach-Object { $_.Lokalny }) + @($noweBiblioteki | ForEach-Object { $_.Lokalny })
$libCp = $libJars -join ";"

$javacOpts = @("--release", $Release, "-encoding", "Cp1250", "-nowarn", "-Xlint:-options", "-proc:none")

# Krok 1: kompilacja wszystkiego naraz - rozwiazuje zaleznosci miedzy modulami bez ustalania kolejnosci
Write-Host "== Kompilacja wszystkich modulow"
$allSources = foreach ($m in $modules) {
  Get-ChildItem -Recurse -Filter *.java $m.FullName | Where-Object {
    $rel = $_.FullName.Substring($src.Length + 1)
    $skipSources -notcontains $rel
  } | ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' }
}
$allSources | Set-Content -Encoding ascii "$work\all-sources.txt"
Invoke-Tool $javac ($javacOpts + @("-cp", $libCp, "-d", "$work\all", "@$work\all-sources.txt"))

# Krok 2: kazdy modul osobno (z wynikiem kroku 1 na classpath), zeby w JAR-ze byly dokladnie jego klasy
Copy-Item -Recurse "$dist\*" $out
foreach ($z in $zamienniki) {
  Remove-Item -Force -ErrorAction SilentlyContinue (Join-Path $out $z.Zastepuje)
  Copy-Item $z.Lokalny (Join-Path (Split-Path (Join-Path $out $z.Zastepuje)) (Split-Path -Leaf $z.Url))
}
foreach ($u in $usuwane) { Remove-Item -Force -ErrorAction SilentlyContinue (Join-Path $out $u) }
foreach ($b in $noweBiblioteki) { Copy-Item $b.Lokalny (Join-Path $out $b.Plik) }
$moduleCp = "$work\all;$libCp"
foreach ($m in $modules) {
  $name = $m.Name
  $classes = "$work\mod\$name"
  New-Item -ItemType Directory -Force $classes | Out-Null
  Write-Host "== Modul $name"

  $sources = Get-ChildItem -Recurse -Filter *.java $m.FullName | Where-Object {
    $skipSources -notcontains $_.FullName.Substring($src.Length + 1)
  } | ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' }
  if ($sources) {
    $sources | Set-Content -Encoding ascii "$work\$name-sources.txt"
    Invoke-Tool $javac ($javacOpts + @("-cp", $moduleCp, "-d", $classes, "@$work\$name-sources.txt"))
  }

  # Zasoby: wszystko poza zrodlami, plikami NetBeans GUI i smieciami edytora
  Get-ChildItem -Recurse -File $m.FullName | Where-Object {
    $_.Extension -notin @(".java", ".form", ".bak", ".xcf") -and $_.Name -notlike "*~"
  } | ForEach-Object {
    $dest = Join-Path $classes $_.FullName.Substring($m.FullName.Length + 1)
    New-Item -ItemType Directory -Force (Split-Path $dest) | Out-Null
    Copy-Item $_.FullName $dest
  }

  $target = Join-Path $out (Get-JarTarget $name)
  $origJar = Join-Path $dist (Get-JarTarget $name)
  $jarArgs = @("--create", "--file", $target)
  if (Test-Path $origJar) {
    # Manifest bierzemy z oryginalnego JAR-a (Main-Class, Class-Path, SplashScreen-Image)
    $mf = "$work\$name.MF"
    Push-Location $work
    try { Invoke-Tool $jar @("--extract", "--file", $origJar, "META-INF/MANIFEST.MF") } finally { Pop-Location }
    Move-Item -Force "$work\META-INF\MANIFEST.MF" $mf
    $jarArgs += @("--manifest", $mf)
  }
  if ($name -eq "orbada") {
    # Orbada.jar trzyma splash w META-INF (manifest: SplashScreen-Image: META-INF/splashscreen.jpg)
    New-Item -ItemType Directory -Force "$classes\META-INF" | Out-Null
    Copy-Item "$src\startup\res\splashscreen.jpg" "$classes\META-INF\splashscreen.jpg"
  }
  Invoke-Tool $jar ($jarArgs + @("-C", $classes, "."))
}

# Nowe sterowniki JDBC (dist-1.2.6 ma tylko stare): pobierane raz z Maven Central do _pobrane\, sprawdzane SHA-256 (Get-Pobrany)
$jdbcDrivers = @(
  # Oracle 12c-26ai; ojdbc6/ojdbc14 z 1.2.6 nowe bazy odrzucaja (ORA-28040)
  @{ Url = "https://repo1.maven.org/maven2/com/oracle/database/jdbc/ojdbc11/23.26.3.0.0/ojdbc11-23.26.3.0.0.jar"
     Sha256 = "764cc3f88454d1be117e155d01ed617467b984c9c68f13090dd6083799d2bb8c"; Plik = "ojdbc11.jar" }
  # Ten sam sterownik dla Javy 8-10 (ojdbc11 ma klasy Javy 11): DriverClassLoaderManager bierze go zamiast ojdbc11.jar,
  # gdy Orbada dziala na Javie starszej niz 11. Manifest tez ma "Class-Path: oraclepki.jar" (oraclepki: klasy Javy 8)
  @{ Url = "https://repo1.maven.org/maven2/com/oracle/database/jdbc/ojdbc8/23.26.3.0.0/ojdbc8-23.26.3.0.0.jar"
     Sha256 = "e568862d2f8ff043b86cda4a2ea896437ae9354ece60a2242ce38fdda9ccc52a"; Plik = "ojdbc8.jar" }
  # Oracle Wallet (F2): bez oraclepki ojdbc11 po cichu pomija wallet (ORA-01017). Wystarczy, ze lezy obok
  # ojdbc11.jar - manifest ojdbc11 ma "Class-Path: oraclepki.jar", wiec wpis w DRIVERS.DRV_EXTRA_LIBRARY zbedny
  @{ Url = "https://repo1.maven.org/maven2/com/oracle/database/security/oraclepki/23.26.3.0.0/oraclepki-23.26.3.0.0.jar"
     Sha256 = "3e180d09700e56f167052c160b3a16ce5a953455187cc60986a853109fff2356"; Plik = "oraclepki.jar" }
  # PostgreSQL 8.2-18 (T6): postgresql-9.3-1101 z 1.2.6 nie zna logowania SCRAM-SHA-256 (domyslne od PG 14)
  @{ Url = "https://repo1.maven.org/maven2/org/postgresql/postgresql/42.7.14/postgresql-42.7.14.jar"
     Sha256 = "73914527305a40cce504b0d3d90b23caf565136912d607ae8ae7c5895512332c"; Plik = "postgresql.jar" }
  # MySQL 5.7-9 (1.3.2): mysql-connector-java-5.1.7 z 1.2.6 nie zna logowania caching_sha2_password (domyslne od MySQL 8)
  # i zamiast bledu serwera sprzed logowania pokazuje "Communications link failure"; klasy Java 8, protobuf
  # potrzebny tylko do X DevAPI
  @{ Url = "https://repo1.maven.org/maven2/com/mysql/mysql-connector-j/26.10.0/mysql-connector-j-26.10.0.jar"
     Sha256 = "cef70caf532833c9ab8f41f74773ce22c08bf503fad215c9c2ee1e9db87e759e"; Plik = "mysql-connector-j.jar" }
  # SQLite (1.3.8): sqlitejdbc z 1.2.6 (zentus, 2008) to SQLite 3.5 bez funkcji pragma_*, RENAME/DROP COLUMN, STRICT,
  # kolumn generowanych i dbstat; xerial sqlite-jdbc z bibliotekami natywnymi (Windows/Linux/macOS), slf4j opcjonalny
  @{ Url = "https://repo1.maven.org/maven2/org/xerial/sqlite-jdbc/3.54.1.0/sqlite-jdbc-3.54.1.0.jar"
     Sha256 = "f8dce420a6016278497f4f0560f65602b9db858de141b541cf91a4644ebe4639"; Plik = "sqlite-jdbc.jar" }
)
foreach ($d in $jdbcDrivers) {
  Copy-Item (Get-Pobrany $d) (Join-Path $out "jdbc\$($d.Plik)")
}

# F15: biblioteki Oracle do wpisu "Oracle" (DRV_EXTRA_LIBRARY w InternalDatabase): orai18n - zestawy znakow inne
# niz UTF-8/ISO (np. EE8MSWIN1250, EE8ISO8859P2), xdb i xmlparserv2 - XMLType. Wersja jak ojdbc11; stare pliki z 1.2.6
# w jdbc\ zostaja dla dawnych sterownikow, nowe w osobnym katalogu
$oracleExtras = @(
  @{ Url = "https://repo1.maven.org/maven2/com/oracle/database/nls/orai18n/23.26.3.0.0/orai18n-23.26.3.0.0.jar"
     Sha256 = "f1583639ab751194b36c36a385ebf3c61655786c059f759066ec91b2e8924ae5"; Plik = "orai18n.jar" }
  @{ Url = "https://repo1.maven.org/maven2/com/oracle/database/xml/xdb/23.26.3.0.0/xdb-23.26.3.0.0.jar"
     Sha256 = "9dbba48cbca58fb5cc3f902e7a5356ad5a0e9bcc8e42bbbe6e66adf1d84f46d5"; Plik = "xdb.jar" }
  @{ Url = "https://repo1.maven.org/maven2/com/oracle/database/xml/xmlparserv2/23.26.3.0.0/xmlparserv2-23.26.3.0.0.jar"
     Sha256 = "b7ee75d15a191eb2005f481a4f87e594c0260aad2e68cc533c3e76ec3eea74c4"; Plik = "xmlparserv2.jar" }
)
New-Item -ItemType Directory -Force (Join-Path $out "jdbc\oracle") | Out-Null
foreach ($d in $oracleExtras) {
  Copy-Item (Get-Pobrany $d) (Join-Path $out "jdbc\oracle\$($d.Plik)")
}

# Wyglad FlatLaf (I7, wtyczka orbada-laf-flatlaf): Light, Dark, IntelliJ, Darcula; Java 8+, Apache 2.0.
# startup.jar dodaje do classpath JAR-y z lib\ rekurencyjnie, wiec wystarczy lib\laf\flatlaf.jar
$flatlaf = @{ Url = "https://repo1.maven.org/maven2/com/formdev/flatlaf/3.6/flatlaf-3.6.jar"
              Sha256 = "2df1e3183600262a15f76aa4ae5acc2c154e884f7672bddaaac66842a37cf3f0" }
New-Item -ItemType Directory -Force (Join-Path $out "lib\laf") | Out-Null
Copy-Item (Get-Pobrany $flatlaf) (Join-Path $out "lib\laf\flatlaf.jar")

# Historia wersji i zmian (Pomoc > Ostatnie zmiany, gdy GitHub niedostepny): changes.json z repo zamiast pliku autora
New-Item -ItemType Directory -Force "$out\doc" | Out-Null
Copy-Item -Force (Join-Path $root "changes.json") "$out\doc\changes.json"

# Brak katalogu fonts nie jest bledem (Application.initTTFFonts), ale tworzymy go dla porzadku
New-Item -ItemType Directory -Force "$out\fonts" | Out-Null

# Bez --add-exports: pl.mpak.usedb i pl.mpak.sky budowane ze zrodel nie siegaja juz do wewnetrznych klas JDK
# (sun.security.util.BitArray, sun.swing.SwingUtilities2 - ROADMAP T4)
$jvmOpts = @("-Xms64M", "-Xmx1024M",
  "-Djava.system.class.loader=pl.mpak.startup.StartupClassLoader")

# F15: wlasna Java w paczce (jak SQL Developer "with JDK") - srodowisko z jlink z JDK, ktorym budujemy (Windows x64).
# Moduly: cale Java SE + zestawy znakow (Cp1250 itp.), polskie formaty dat i liczb, PKCS#11 i magazyn Windows,
# Kerberos i DNS dla ojdbc (LDAP, logowanie Kerberos), sun.misc dla starszych bibliotek
if (-not $BezJre) {
  $jlink = Join-Path $jdk "bin\jlink.exe"
  # bez katalogu jmods jlink sklada obraz z samego JDK (JEP 493, np. Temurin 27)
  if (-not (Test-Path $jlink)) { throw "Brak jlink w '$jdk' - pelny JDK albo -BezJre" }
  $jreModules = @("java.se", "jdk.charsets", "jdk.localedata", "jdk.unsupported", "jdk.zipfs", "jdk.crypto.cryptoki",
    "jdk.crypto.mscapi", "jdk.security.auth", "jdk.security.jgss", "jdk.naming.dns", "jdk.net", "jdk.accessibility",
    "jdk.management") -join ","
  Write-Host "== Java w paczce (jlink): $out\jre"
  Invoke-Tool $jlink @("--add-modules", $jreModules, "--include-locales=en,pl", "--output", "$out\jre",
    "--strip-debug", "--no-header-files", "--no-man-pages", "--compress=zip-6")
}

# orbada.bat: wlasna Java (jre\bin\javaw.exe) albo javaw z PATH (paczka -BezJre)
$javaChoice = @(
  'set "ORBADA_JAVA=javaw"',
  'if exist "%~dp0jre\bin\javaw.exe" set "ORBADA_JAVA=%~dp0jre\bin\javaw.exe"')
@('@echo off') + $javaChoice + @(
  "start """" ""%ORBADA_JAVA%"" $($jvmOpts -join ' ') -jar startup.jar %1 %2 %3 %4"
) | Set-Content -Encoding ascii "$out\orbada.bat"
# Tryb diagnostyczny (zawieszenia, brak pamieci): te same limity pamieci co orbada.bat, dziennik w
# %USERPROFILE%\.orbada\diag (pl.mpak.orbada.core.Diagnostics), zrzut sterty przy OutOfMemoryError
@(
  '@echo off',
  'set ORBADA_DIAG=%USERPROFILE%\.orbada\diag',
  'if not exist "%ORBADA_DIAG%" mkdir "%ORBADA_DIAG%"') + $javaChoice + @(
  "start """" ""%ORBADA_JAVA%"" $($jvmOpts -join ' ') -XX:+HeapDumpOnOutOfMemoryError ""-XX:HeapDumpPath=%ORBADA_DIAG%"" ""-Dorbada.diag=%ORBADA_DIAG%"" -jar startup.jar %1 %2 %3 %4"
) | Set-Content -Encoding ascii "$out\orbada-diag.bat"
# orbada.vbs (start bez okna konsoli) z 1.2.6 mial stare limity pamieci - ten sam wybor Javy co orbada.bat
@(
  'Set shell = CreateObject("WScript.Shell")',
  'Set fso = CreateObject("Scripting.FileSystemObject")',
  'dir = fso.GetParentFolderName(WScript.ScriptFullName)',
  'java = "javaw"',
  'If fso.FileExists(dir & "\jre\bin\javaw.exe") Then java = """" & dir & "\jre\bin\javaw.exe"""',
  'shell.CurrentDirectory = dir',
  "shell.Run java & "" $($jvmOpts -join ' ') -jar startup.jar"", 0"
) | Set-Content -Encoding ascii "$out\orbada.vbs"
Write-Host "== Gotowe: $out"

if ($Run) {
  Push-Location $out
  try {
    & $java @jvmOpts -jar startup.jar
  } finally { Pop-Location }
}

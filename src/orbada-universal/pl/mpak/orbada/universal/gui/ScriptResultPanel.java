package pl.mpak.orbada.universal.gui;

import java.awt.Color;
import java.awt.Font;
import java.io.BufferedReader;
import java.sql.SQLException;
import java.util.EventObject;
import java.io.Closeable;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.BufferedWriter;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.lang.reflect.InvocationTargetException;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Locale;
import java.awt.BorderLayout;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.event.AncestorEvent;
import javax.swing.event.AncestorListener;
import javax.swing.JTabbedPane;
import javax.swing.text.BadLocationException;
import javax.swing.text.Style;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import pl.mpak.orbada.plugins.IViewAccesibilities;
import pl.mpak.orbada.plugins.PleaseWait;
import pl.mpak.orbada.universal.OrbadaUniversalPlugin;
import pl.mpak.sky.gui.mr.ModalResult;
import pl.mpak.sky.gui.swing.MessageBox;
import pl.mpak.sky.gui.swing.SwingUtil;
import pl.mpak.usedb.core.Command;
import pl.mpak.usedb.core.CommandListener;
import pl.mpak.usedb.core.Database;
import pl.mpak.usedb.core.Query;
import pl.mpak.usedb.core.QueryField;
import pl.mpak.usedb.script.ErrorScriptEventObject;
import pl.mpak.usedb.script.SQLScript;
import pl.mpak.usedb.script.ScriptListener;
import pl.mpak.usedb.script.SqlPlusHost;
import pl.mpak.usedb.util.SQLUtil;
import pl.mpak.util.ExceptionUtil;
import pl.mpak.util.FileUtil;
import pl.mpak.util.StringManager;
import pl.mpak.util.StringManagerFactory;
import pl.mpak.util.StringUtil;
import pl.mpak.util.TextTransfer;
import pl.mpak.util.files.FileExtensionFilter;
import pl.mpak.util.task.Task;

/**
 *
 * @author  akaluza
 */
public class ScriptResultPanel extends javax.swing.JPanel implements Closeable {
  
  private final StringManager stringManager = StringManagerFactory.getStringManager(OrbadaUniversalPlugin.class);

  private Task scriptTask;
  private ArrayList<Integer> errorList;
  private StringBuilder errorListText;
  private int errorPointer;
  private int resultLength;
  private Command command;
  private CommandListener commandListener;
  private IViewAccesibilities accesibilities;
  private boolean firstShown;
  /** ORBADA (I27): SPOOL - kopia wyniku skryptu w pliku */
  private final Object spoolLock = new Object();
  private Writer spoolWriter;

  /** Creates new form QueryHistoryPanel */
  public ScriptResultPanel(IViewAccesibilities accesibilities) {
    this.accesibilities = accesibilities;
    errorList = new ArrayList<Integer>();
    errorListText = new StringBuilder();
    initComponents();
    init();
  }
  
  private void init() {
    textResult.setFont(new Font(Font.MONOSPACED, Font.PLAIN, textResult.getFont().getSize()));

    Style style = ((StyledDocument)textResult.getDocument()).addStyle("text", null);
    StyleConstants.setFontFamily(style, Font.MONOSPACED);
    StyleConstants.setForeground(style, textResult.getForeground());

    style = ((StyledDocument)textResult.getDocument()).addStyle("error", null);
    StyleConstants.setFontFamily(style, Font.MONOSPACED);
    StyleConstants.setBold(style, true);
    StyleConstants.setForeground(style, Color.RED);

    clearErrorList();
  }

  private void clearErrorList() {
    cmGotoNextError.setEnabled(false);
    cmGotoPrevError.setEnabled(false);
    errorList.clear();
    errorListText.setLength(0);
    errorPointer = -1;
    resultLength = 0;
  }

  private void activateErrorList() {
    cmGotoNextError.setEnabled(errorList.size() > 0);
    cmGotoPrevError.setEnabled(false);
  }

  private void enableErrorList() {
    cmGotoNextError.setEnabled(errorPointer < errorList.size() -1);
    cmGotoPrevError.setEnabled(errorPointer > 0);
    cmCopyErrorToClipboard.setEnabled(errorList.size() > 0);
  }

  private void updatePositionError() {
    final int offset = errorList.get(errorPointer);
    textResult.setCaretPosition(offset);
    java.awt.EventQueue.invokeLater(new Runnable() {
      public void run() {
        try {
          textResult.scrollRectToVisible(textResult.modelToView(offset));
        } catch (BadLocationException ex) {
          ExceptionUtil.processException(ex);
        }
      }
    });
  }
  
  public void append(final String text) {
    writeSpool(text);
    java.awt.EventQueue.invokeLater(new Runnable() {
      public void run() {
        resultLength += text.length();
        StyledDocument doc = (StyledDocument)textResult.getDocument();
        try {
          doc.insertString(doc.getLength(), text, doc.getStyle("text"));
        } catch (BadLocationException ex) {
          ExceptionUtil.processException(ex);
        }
      }
    });
    if (!firstShown) {
      final JTabbedPane pane = (JTabbedPane)SwingUtil.getOwnerComponent(JTabbedPane.class, this);
      if (pane != null) {
        java.awt.EventQueue.invokeLater(new Runnable() {
          public void run() {
            pane.setSelectedComponent(ScriptResultPanel.this);
          }
        });
      }
    }
  }
  
  public void appendError(final String text, final String cmd) {
    writeSpool(text);
    java.awt.EventQueue.invokeLater(new Runnable() {
      public void run() {
        errorList.add(resultLength);
        StyledDocument doc = (StyledDocument)textResult.getDocument();
        try {
          doc.insertString(doc.getLength(), text, doc.getStyle("error"));
          errorListText.append(cmd +"\n" +text);
        } catch (BadLocationException ex) {
          ExceptionUtil.processException(ex);
        }
        resultLength += text.length();
      }
    });
    if (!firstShown) {
      final JTabbedPane pane = (JTabbedPane)SwingUtil.getOwnerComponent(JTabbedPane.class, this);
      if (pane != null) {
        java.awt.EventQueue.invokeLater(new Runnable() {
          public void run() {
            pane.setSelectedComponent(ScriptResultPanel.this);
          }
        });
      }
    }
  }

  public void execute(Database database, final String text) {
    execute(database, text, null);
  }

  // ----------------------------------------------------------------------------------- ORBADA (I27): SQL*Plus

  private static boolean isOracle(Database database) {
    if ("Oracle".equalsIgnoreCase(database.getDriverType())) {
      return true;
    }
    try {
      String product = database.getMetaData() == null ? null : database.getMetaData().getDatabaseProductName();
      return product != null && product.toLowerCase(Locale.ROOT).indexOf("oracle") >= 0;
    } catch (SQLException ex) {
      return false;
    }
  }

  private void writeSpool(String text) {
    synchronized (spoolLock) {
      if (spoolWriter != null) {
        try {
          spoolWriter.write(text.replace("\n", System.getProperty("line.separator")));
          spoolWriter.flush();
        } catch (IOException ex) {
          closeSpool();
          appendError("SPOOL: " + ex.getMessage() + "\n", "SPOOL");
        }
      }
    }
  }

  private void openSpool(File file, boolean appendToFile) throws IOException {
    synchronized (spoolLock) {
      closeSpool();
      if (file != null) {
        spoolWriter = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file, appendToFile)));
      }
    }
  }

  private void closeSpool() {
    synchronized (spoolLock) {
      if (spoolWriter != null) {
        try {
          spoolWriter.close();
        } catch (IOException ex) {
          ExceptionUtil.processException(ex);
        }
        spoolWriter = null;
      }
    }
  }

  /** Pytanie o wartosc zmiennej (&amp;x, ACCEPT); null - anulowano */
  private String askValueDialog(String name, String prompt, String defaultValue, boolean hide) {
    String message = prompt != null && prompt.length() > 0 ? prompt
      : MessageFormat.format(stringManager.getString("ScriptResultPanel-sqlplus-value"), name);
    final JTextField field = hide ? new JPasswordField(30) : new JTextField(30);
    if (defaultValue != null) {
      field.setText(defaultValue);
      field.selectAll();
    }
    field.addAncestorListener(new AncestorListener() {
      public void ancestorAdded(AncestorEvent event) {
        field.requestFocusInWindow();
      }
      public void ancestorRemoved(AncestorEvent event) {
      }
      public void ancestorMoved(AncestorEvent event) {
      }
    });
    JPanel panel = new JPanel(new BorderLayout(4, 4));
    panel.add(new JLabel(message), BorderLayout.NORTH);
    panel.add(field, BorderLayout.CENTER);
    int r = JOptionPane.showConfirmDialog(SwingUtil.getRootFrame(), panel,
      stringManager.getString("ScriptResultPanel-sqlplus-value-title"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
    return r == JOptionPane.OK_OPTION ? field.getText() : null;
  }

  private class PanelSqlPlusHost implements SqlPlusHost {
    public String askValue(final String name, final String prompt, final String defaultValue, final boolean hide) {
      final String[] result = new String[1];
      Runnable r = new Runnable() {
        public void run() {
          result[0] = askValueDialog(name, prompt, defaultValue, hide);
        }
      };
      if (java.awt.EventQueue.isDispatchThread()) {
        r.run();
      } else {
        try {
          java.awt.EventQueue.invokeAndWait(r);
        } catch (InterruptedException ex) {
          Thread.currentThread().interrupt();
          return null;
        } catch (InvocationTargetException ex) {
          ExceptionUtil.processException(ex);
          return null;
        }
      }
      return result[0];
    }
    public void print(String text) {
      append(text + "\n");
    }
    public void error(String text) {
      appendError(text.endsWith("\n") ? text : text + "\n", text);
    }
    public void spool(File file, boolean appendToFile) throws IOException {
      openSpool(file, appendToFile);
    }
  }

  /** Czy polecenie zmienia rekordy (INSERT/UPDATE/DELETE/MERGE/UPSERT, WITH ... DML) - wtedy liczba rekordow ma sens. */
  static boolean isDml(String sql) {
    if (sql == null) {
      return false;
    }
    int i = 0;
    int n = sql.length();
    while (i < n) {
      char c = sql.charAt(i);
      if (Character.isWhitespace(c) || c == '(') {
        i++;
      }
      else if (sql.startsWith("--", i)) {
        int e = sql.indexOf('\n', i);
        i = e < 0 ? n : e + 1;
      }
      else if (sql.startsWith("/*", i)) {
        int e = sql.indexOf("*/", i + 2);
        i = e < 0 ? n : e + 2;
      }
      else {
        break;
      }
    }
    int s = i;
    while (i < n && Character.isLetter(sql.charAt(i))) {
      i++;
    }
    String w = sql.substring(s, i).toUpperCase(Locale.ROOT);
    return w.equals("INSERT") || w.equals("UPDATE") || w.equals("DELETE") || w.equals("MERGE")
      || w.equals("UPSERT") || w.equals("REPLACE") || w.equals("WITH");
  }

  /**
   * Wykonanie skryptu. Dla Oracle w trybie SQL*Plus (DEFINE, &amp;x, @plik, SPOOL, ...); scriptFile - plik z edytora
   * (katalog dla @plik i SPOOL), moze byc null.
   */
  public void execute(Database database, final String text, File scriptFile) {
    if (textResult.getDocument().getLength() > 0) {
      switch (MessageBox.show(SwingUtil.getRootFrame(), stringManager.getString("ScriptResultPanel-clear_result-title"), stringManager.getString("ScriptResultPanel-clear_result-q"), ModalResult.YESNOCANCEL, MessageBox.QUESTION)) {
        case ModalResult.CANCEL:
          return;
        case ModalResult.YES:
          cmClearContent.performe();
      }
    }
    else if (MessageBox.show(SwingUtil.getRootFrame(), stringManager.getString("script"), stringManager.getString("ScriptResultPanel-exec_script-q"), ModalResult.YESNO, MessageBox.QUESTION) != ModalResult.YES) {
      return;
    }
    
    final SQLScript script = new SQLScript(database);
    if (isOracle(database)) {
      script.setSqlPlus(true);
      script.setSqlPlusHost(new PanelSqlPlusHost());
      script.setBaseDir(scriptFile == null ? null : scriptFile.getAbsoluteFile().getParentFile());
    }
    script.addScriptListener(new ScriptListener() {
      String cmdText;
      public void beforeScript(EventObject evt) {
      }
      public void beforeCommand(EventObject evt) {
        Command command = (Command)evt.getSource();
        String sqlText = SQLUtil.removeWhiteSpaces(command.getSqlText());
        cmdText = sqlText.substring(0, Math.min(100, sqlText.length()));
        if (sqlText.length() > 100) {
          cmdText = cmdText +"...";
        }
        append(cmdText +"\n");
      }
      public void afterCommand(EventObject evt) {
        Command command = (Command)evt.getSource();
        String result;
        if (command.getUpdateCount() >= 0 && isDml(command.getSqlText())) {
          result = command.getUpdateCount() +" " +stringManager.getString("records-updated-count");
        }
        else {
          // DDL, blok PL/SQL, CALL itp. - liczba rekordow nic nie mowi (0 albo -1)
          result = stringManager.getString("command-executed");
        }
        append(result +", " +StringUtil.formatTime(command.getExecutionTime()) +"\n\n");
      }
      public void beforeQuery(EventObject evt) {
        Query query = (Query)evt.getSource();
        String sqlText = SQLUtil.removeWhiteSpaces(query.getSqlText());
        cmdText = sqlText.substring(0, Math.min(100, sqlText.length()));
        if (sqlText.length() > 100) {
          cmdText = cmdText +"...";
        }
        append(cmdText +"\n");
      }
      public void afterQuery(EventObject evt) {
        Query query = (Query)evt.getSource();
        StringBuilder line = new StringBuilder();
        for (int i=0; i<query.getFieldCount(); i++) {
          QueryField field = query.getField(i);
          line.append(field.getDisplayName());
          int length = Math.max(field.getDisplaySize(), field.getDisplayName().length());
          for (int c=0; c<length -field.getDisplayName().length() +1; c++) {
            line.append(' ');
          }
        }
        line.append("\n");
        append(line.toString());
        line.setLength(0);
        for (int i=0; i<query.getFieldCount(); i++) {
          QueryField field = query.getField(i);
          int length = Math.max(field.getDisplaySize(), field.getDisplayName().length());
          for (int c=0; c<length; c++) {
            line.append('-');
          }
          line.append(' ');
        }
        line.append("\n");
        append(line.toString());
        int records = 0;
        try {
          while (!query.eof()) {
            line.setLength(0);
            for (int i = 0; i < query.getFieldCount(); i++) {
              QueryField field = query.getField(i);
              String value = field.getString();
              line.append(value);
              int length = Math.max(field.getDisplaySize(), field.getDisplayName().length());
              for (int c = 0; c < length -value.length() + 1; c++) {
                line.append(' ');
              }
            }
            records++;
            line.append("\n");
            append(line.toString());
            query.next();
          }
        } catch (Exception ex) {
          appendError(ex.getMessage() +"\n", cmdText);
        }

        append("\n");
        append(records +" " +stringManager.getString("records-selected-count") +", " +StringUtil.formatTime(query.getOpeningTime()) +"\n\n");
      }
      public boolean errorOccured(ErrorScriptEventObject evt) {
        appendError(((Throwable)evt.getSource()).getMessage() +"\n\n", cmdText);
        return false;
      }
      public void afterScript(EventObject evt) {
        append(stringManager.getString("ScriptResultPanel-script_end") +" " +StringUtil.formatTime(script.getScriptTime()) +"\n");
        append(stringManager.getString("ScriptResultPanel-script_errors") +" " +script.getErrorCount() +"\n\n");
      }
    });
    database.getTaskPool().addTask(scriptTask = new Task(stringManager.getString("ScriptResultPanel-executor-task-3d")) {
      public void run() {
        cmCancelScript.setEnabled(true);
        PleaseWait wait = PleaseWait.createSqlWait(stringManager.getString("ScriptResultPanel-script_executing"), 2000);
        accesibilities.getApplication().startPleaseWait(wait);
        try {
          script.execute(new BufferedReader(new StringReader(text)));
        } catch (IOException ex) {
          errorList.add(textResult.getCaretPosition());
          append(ex.getMessage() +"\n");
          ExceptionUtil.processException(ex);
        }
        finally {
          closeSpool();
          accesibilities.getApplication().stopPleaseWait(wait);
          cmCancelScript.setEnabled(false);
          activateErrorList();
          scriptTask = null;
        }
      }
    });
  }

  public void setCommand(Command command) {
    if (this.command != command) {
      if (this.command != null) {
        this.command.removeCommandListener(getCommandListener());
      }
      this.command = command;
      if (this.command != null) {
        this.command.addCommandListener(getCommandListener());
        //cmClearContent.performe();
      }
    }
  }

  private CommandListener getCommandListener() {
    if (commandListener == null) {
      commandListener = new CommandListener() {
        public void beforeExecute(EventObject e) {
          firstShown = false;
          java.awt.EventQueue.invokeLater(new Runnable() {
            public void run() {
              cmCancelScript.setEnabled(true);
            }
          });
        }
        public void afterExecute(final EventObject e) {
          java.awt.EventQueue.invokeLater(new Runnable() {
            public void run() {
              cmCancelScript.setEnabled(false);
            }
          });
        }
        public void errorPerformed(EventObject e) {
          java.awt.EventQueue.invokeLater(new Runnable() {
            public void run() {
              cmCancelScript.setEnabled(false);
            }
          });
        }
      };
    }
    return commandListener;
  }

  public void close() throws IOException {
  }
  
  /** This method is called from within the constructor to
   * initialize the form.
   * WARNING: Do NOT modify this code. The content of this method is
   * always regenerated by the Form Editor.
   */
    // <editor-fold defaultstate="collapsed" desc="Generated Code">//GEN-BEGIN:initComponents
    private void initComponents() {

        cmClearContent = new pl.mpak.sky.gui.swing.Action();
        cmSaveToFile = new pl.mpak.sky.gui.swing.Action();
        cmCancelScript = new pl.mpak.sky.gui.swing.Action();
        cmGotoNextError = new pl.mpak.sky.gui.swing.Action();
        cmGotoPrevError = new pl.mpak.sky.gui.swing.Action();
        cmCopyErrorToClipboard = new pl.mpak.sky.gui.swing.Action();
        panelEditData = new javax.swing.JPanel();
        jToolBar1 = new javax.swing.JToolBar();
        buttonClear = new pl.mpak.sky.gui.swing.comp.ToolButton();
        buttonSave = new pl.mpak.sky.gui.swing.comp.ToolButton();
        jSeparator1 = new javax.swing.JToolBar.Separator();
        buttonCancelScript = new pl.mpak.sky.gui.swing.comp.ToolButton();
        jSeparator2 = new javax.swing.JToolBar.Separator();
        buttonGotoNextError = new pl.mpak.sky.gui.swing.comp.ToolButton();
        buttonGotoPrevError = new pl.mpak.sky.gui.swing.comp.ToolButton();
        buttonCopyErrorToClipboard = new pl.mpak.sky.gui.swing.comp.ToolButton();
        jScrollPane1 = new javax.swing.JScrollPane();
        textResult = new pl.mpak.sky.gui.swing.comp.EditorPane();

        cmClearContent.setActionCommandKey("cmClearContent");
        cmClearContent.setSmallIcon(pl.mpak.sky.gui.swing.ImageManager.getImage("/pl/mpak/res/icons/clear.gif")); // NOI18N
        cmClearContent.setText(stringManager.getString("cmClearContent-text")); // NOI18N
        cmClearContent.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                cmClearContentActionPerformed(evt);
            }
        });

        cmSaveToFile.setActionCommandKey("cmSaveToFile");
        cmSaveToFile.setSmallIcon(pl.mpak.sky.gui.swing.ImageManager.getImage("/pl/mpak/res/icons/save16.gif")); // NOI18N
        cmSaveToFile.setText(stringManager.getString("cmSaveToFile-text")); // NOI18N
        cmSaveToFile.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                cmSaveToFileActionPerformed(evt);
            }
        });

        cmCancelScript.setActionCommandKey("cmCancelScript");
        cmCancelScript.setEnabled(false);
        cmCancelScript.setSmallIcon(pl.mpak.sky.gui.swing.ImageManager.getImage("/pl/mpak/res/icons/cancel.gif")); // NOI18N
        cmCancelScript.setText(stringManager.getString("cmCancelScript-text")); // NOI18N
        cmCancelScript.setTooltip(stringManager.getString("cmCancelScript-hint")); // NOI18N
        cmCancelScript.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                cmCancelScriptActionPerformed(evt);
            }
        });

        cmGotoNextError.setActionCommandKey("cmGotoNextError");
        cmGotoNextError.setSmallIcon(pl.mpak.sky.gui.swing.ImageManager.getImage("/pl/mpak/res/icons/next_error.gif")); // NOI18N
        cmGotoNextError.setText(stringManager.getString("cmGotoNextError-text")); // NOI18N
        cmGotoNextError.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                cmGotoNextErrorActionPerformed(evt);
            }
        });

        cmGotoPrevError.setActionCommandKey("cmGotoPrevError");
        cmGotoPrevError.setSmallIcon(pl.mpak.sky.gui.swing.ImageManager.getImage("/pl/mpak/res/icons/prev_error.gif")); // NOI18N
        cmGotoPrevError.setText(stringManager.getString("cmGotoPrevError-text")); // NOI18N
        cmGotoPrevError.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                cmGotoPrevErrorActionPerformed(evt);
            }
        });

        cmCopyErrorToClipboard.setSmallIcon(pl.mpak.sky.gui.swing.ImageManager.getImage("/pl/mpak/res/icons/copy-error.gif")); // NOI18N
        cmCopyErrorToClipboard.setText(stringManager.getString("cmCopyErrorToClipboard-text")); // NOI18N
        cmCopyErrorToClipboard.setTooltip(stringManager.getString("cmCopyErrorToClipboard-hint")); // NOI18N
        cmCopyErrorToClipboard.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                cmCopyErrorToClipboardActionPerformed(evt);
            }
        });

        addComponentListener(new java.awt.event.ComponentAdapter() {
            public void componentShown(java.awt.event.ComponentEvent evt) {
                formComponentShown(evt);
            }
        });
        setLayout(new java.awt.BorderLayout());

        panelEditData.setLayout(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));

        jToolBar1.setFloatable(false);
        jToolBar1.setRollover(true);

        buttonClear.setAction(cmClearContent);
        buttonClear.setHorizontalTextPosition(javax.swing.SwingConstants.CENTER);
        buttonClear.setVerticalTextPosition(javax.swing.SwingConstants.BOTTOM);
        jToolBar1.add(buttonClear);

        buttonSave.setAction(cmSaveToFile);
        buttonSave.setHorizontalTextPosition(javax.swing.SwingConstants.CENTER);
        buttonSave.setVerticalTextPosition(javax.swing.SwingConstants.BOTTOM);
        jToolBar1.add(buttonSave);
        jToolBar1.add(jSeparator1);

        buttonCancelScript.setAction(cmCancelScript);
        buttonCancelScript.setHorizontalTextPosition(javax.swing.SwingConstants.CENTER);
        buttonCancelScript.setVerticalTextPosition(javax.swing.SwingConstants.BOTTOM);
        jToolBar1.add(buttonCancelScript);
        jToolBar1.add(jSeparator2);

        buttonGotoNextError.setAction(cmGotoNextError);
        buttonGotoNextError.setHorizontalTextPosition(javax.swing.SwingConstants.CENTER);
        buttonGotoNextError.setVerticalTextPosition(javax.swing.SwingConstants.BOTTOM);
        jToolBar1.add(buttonGotoNextError);

        buttonGotoPrevError.setAction(cmGotoPrevError);
        buttonGotoPrevError.setHorizontalTextPosition(javax.swing.SwingConstants.CENTER);
        buttonGotoPrevError.setVerticalTextPosition(javax.swing.SwingConstants.BOTTOM);
        jToolBar1.add(buttonGotoPrevError);

        buttonCopyErrorToClipboard.setAction(cmCopyErrorToClipboard);
        buttonCopyErrorToClipboard.setHorizontalTextPosition(javax.swing.SwingConstants.CENTER);
        buttonCopyErrorToClipboard.setVerticalTextPosition(javax.swing.SwingConstants.BOTTOM);
        jToolBar1.add(buttonCopyErrorToClipboard);

        panelEditData.add(jToolBar1);

        add(panelEditData, java.awt.BorderLayout.PAGE_START);

        textResult.setEditable(false);
        jScrollPane1.setViewportView(textResult);

        add(jScrollPane1, java.awt.BorderLayout.CENTER);
    }// </editor-fold>//GEN-END:initComponents

  private void cmClearContentActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cmClearContentActionPerformed
    clearErrorList();
    textResult.setText("");
}//GEN-LAST:event_cmClearContentActionPerformed

  private void cmSaveToFileActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cmSaveToFileActionPerformed
    File file = FileUtil.selectFileToSave(this, new FileExtensionFilter[] {new FileExtensionFilter(stringManager.getString("text-files"), new String[] { ".txt" })});
    if (file != null) {
      try {
        PrintWriter pw = new PrintWriter(new FileOutputStream(file));
        pw.write(textResult.getText());
        pw.close();
      } catch (FileNotFoundException ex) {
        MessageBox.show(this, stringManager.getString("error"), ex.getMessage(), ModalResult.OK, MessageBox.ERROR);
      }

    }
  }//GEN-LAST:event_cmSaveToFileActionPerformed

private void cmCancelScriptActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cmCancelScriptActionPerformed
  if (scriptTask != null) {
    scriptTask.setCanceled(true);
  }
  else if (command != null && command.getState() == Command.State.EXECUTEING) {
    try {
      command.cancel();
    } catch (SQLException ex) {
      append(ex.getMessage() +"\n");
      ExceptionUtil.processException(ex);
    }
  }
}//GEN-LAST:event_cmCancelScriptActionPerformed

private void cmGotoNextErrorActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cmGotoNextErrorActionPerformed
  errorPointer++;
  updatePositionError();
  enableErrorList();
}//GEN-LAST:event_cmGotoNextErrorActionPerformed

private void cmGotoPrevErrorActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cmGotoPrevErrorActionPerformed
  errorPointer--;
  updatePositionError();
  enableErrorList();
}//GEN-LAST:event_cmGotoPrevErrorActionPerformed

  private void cmCopyErrorToClipboardActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_cmCopyErrorToClipboardActionPerformed
    new TextTransfer().setClipboardContents(errorListText.toString());
  }//GEN-LAST:event_cmCopyErrorToClipboardActionPerformed

  private void formComponentShown(java.awt.event.ComponentEvent evt) {//GEN-FIRST:event_formComponentShown
    firstShown = true;
  }//GEN-LAST:event_formComponentShown
  
  
    // Variables declaration - do not modify//GEN-BEGIN:variables
    private pl.mpak.sky.gui.swing.comp.ToolButton buttonCancelScript;
    private pl.mpak.sky.gui.swing.comp.ToolButton buttonClear;
    private pl.mpak.sky.gui.swing.comp.ToolButton buttonCopyErrorToClipboard;
    private pl.mpak.sky.gui.swing.comp.ToolButton buttonGotoNextError;
    private pl.mpak.sky.gui.swing.comp.ToolButton buttonGotoPrevError;
    private pl.mpak.sky.gui.swing.comp.ToolButton buttonSave;
    private pl.mpak.sky.gui.swing.Action cmCancelScript;
    private pl.mpak.sky.gui.swing.Action cmClearContent;
    private pl.mpak.sky.gui.swing.Action cmCopyErrorToClipboard;
    private pl.mpak.sky.gui.swing.Action cmGotoNextError;
    private pl.mpak.sky.gui.swing.Action cmGotoPrevError;
    private pl.mpak.sky.gui.swing.Action cmSaveToFile;
    private javax.swing.JScrollPane jScrollPane1;
    private javax.swing.JToolBar.Separator jSeparator1;
    private javax.swing.JToolBar.Separator jSeparator2;
    private javax.swing.JToolBar jToolBar1;
    private javax.swing.JPanel panelEditData;
    private pl.mpak.sky.gui.swing.comp.EditorPane textResult;
    // End of variables declaration//GEN-END:variables

}

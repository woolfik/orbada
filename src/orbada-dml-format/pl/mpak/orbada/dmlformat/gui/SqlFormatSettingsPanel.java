package pl.mpak.orbada.dmlformat.gui;

import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.SpinnerNumberModel;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;
import pl.mpak.orbada.dmlformat.Messages;
import pl.mpak.orbada.dmlformat.SqlFormatSettings;
import pl.mpak.orbada.plugins.IApplication;
import pl.mpak.orbada.plugins.ISettingsComponent;
import pl.mpak.orbada.util.sql.SqlFormatter;

/**
 * ORBADA (I5): ustawienia formatera SQL z podgladem.
 */
public class SqlFormatSettingsPanel extends JPanel implements ISettingsComponent {

  private static final long serialVersionUID = 1L;

  private final static String SAMPLE =
    "select d.dname, count(*) cnt, case when sum(e.sal) > 10000 then 'H' else 'L' end lvl from dept d join emp e "
    + "on e.deptno = d.deptno where d.loc in (select loc from locations where active = 1) and e.sal > 0 "
    + "group by d.dname order by 2 desc;\n\n"
    + "begin for r in (select id from t) loop if r.id > 0 then update t set x = x + 1 where id = r.id; "
    + "end if; end loop; exception when others then null; end;";

  /** Kolejnosc pozycji listy wielkosci liter */
  private final static SqlFormatter.KeywordCase[] CASES = {
    SqlFormatter.KeywordCase.LOWER, SqlFormatter.KeywordCase.UPPER, SqlFormatter.KeywordCase.UNCHANGED};

  private final IApplication application;
  private final JComboBox<String> comboCase = new JComboBox<String>(new String[] {
    Messages.getString("SqlFormatSettingsPanel.case-lower"), Messages.getString("SqlFormatSettingsPanel.case-upper"),
    Messages.getString("SqlFormatSettingsPanel.case-unchanged")});
  private final JSpinner spinIndent = new JSpinner(new SpinnerNumberModel(2, 1, 8, 1));
  private final JCheckBox checkLists = new JCheckBox(Messages.getString("SqlFormatSettingsPanel.break-lists"));
  private final JCheckBox checkJoinOn = new JCheckBox(Messages.getString("SqlFormatSettingsPanel.join-on-same-line"));
  private final JTextArea preview = new JTextArea(14, 60);

  public SqlFormatSettingsPanel(IApplication application) {
    this.application = application;
    setLayout(new BorderLayout(4, 4));
    JPanel top = new JPanel(new GridBagLayout());
    GridBagConstraints c = new GridBagConstraints();
    c.insets = new Insets(4, 4, 4, 4);
    c.anchor = GridBagConstraints.WEST;
    top.add(new JLabel(Messages.getString("SqlFormatSettingsPanel.keyword-case")), c);
    c.gridx = 1;
    top.add(comboCase, c);
    c.gridx = 0;
    c.gridy = 1;
    top.add(new JLabel(Messages.getString("SqlFormatSettingsPanel.indent")), c);
    c.gridx = 1;
    top.add(spinIndent, c);
    c.gridx = 0;
    c.gridy = 2;
    c.gridwidth = 2;
    top.add(checkLists, c);
    c.gridy = 3;
    top.add(checkJoinOn, c);
    c.gridy = 4;
    top.add(new JLabel(Messages.getString("SqlFormatSettingsPanel.preview")), c);
    c.gridx = 2;
    c.gridy = 0;
    c.weightx = 1;
    top.add(new JLabel(), c);
    add(top, BorderLayout.NORTH);
    preview.setEditable(false);
    preview.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
    add(new JScrollPane(preview), BorderLayout.CENTER);

    ActionListener al = new ActionListener() {
      public void actionPerformed(ActionEvent e) {
        updatePreview();
      }
    };
    comboCase.addActionListener(al);
    checkLists.addActionListener(al);
    checkJoinOn.addActionListener(al);
    spinIndent.addChangeListener(new ChangeListener() {
      public void stateChanged(ChangeEvent e) {
        updatePreview();
      }
    });
    restoreSettings();
  }

  private SqlFormatter.Options current() {
    SqlFormatter.Options o = new SqlFormatter.Options();
    o.keywordCase = CASES[Math.max(0, comboCase.getSelectedIndex())];
    o.indent = ((Number)spinIndent.getValue()).intValue();
    o.breakLists = checkLists.isSelected();
    o.joinOnSameLine = checkJoinOn.isSelected();
    return o;
  }

  private static int caseToIndex(SqlFormatter.KeywordCase kc) {
    for (int i = 0; i < CASES.length; i++) {
      if (CASES[i] == kc) {
        return i;
      }
    }
    return 0;
  }

  private void updatePreview() {
    preview.setText(SqlFormatter.format(SAMPLE, current()));
    preview.setCaretPosition(0);
  }

  public void restoreSettings() {
    SqlFormatter.Options o = SqlFormatSettings.options(application);
    comboCase.setSelectedIndex(caseToIndex(o.keywordCase));
    spinIndent.setValue(Integer.valueOf(o.indent));
    checkLists.setSelected(o.breakLists);
    checkJoinOn.setSelected(o.joinOnSameLine);
    updatePreview();
  }

  public void applySettings() {
    SqlFormatSettings.store(application, current());
  }

  public void cancelSettings() {
  }

}

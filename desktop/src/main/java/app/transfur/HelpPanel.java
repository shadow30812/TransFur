package app.transfur;

import javax.swing.*;
import java.awt.*;
import javax.swing.event.*;

final class HelpPanel extends JPanel {
    final JTextField search=new JTextField();
    final JList<Guide> topics=new JList<>();
    final JTextArea article=new JTextArea();
    HelpPanel() {
        super(new BorderLayout(0,10));
        search.putClientProperty("JTextField.placeholderText","Search Help · pairing, Wi-Fi Direct, resume…");
        search.getAccessibleContext().setAccessibleName("Search Help");
        search.putClientProperty("JTextField.showClearButton",true);
        add(search,BorderLayout.NORTH);
        topics.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        topics.setFixedCellHeight(32);
        topics.setCellRenderer(Desktop.plainRenderer());
        article.setEditable(false);
        article.setLineWrap(true);
        article.setWrapStyleWord(true);
        article.setFont(UIManager.getFont("Label.font").deriveFont(15f));
        article.setMargin(new Insets(14,16,16,16));
        JSplitPane split=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,new JScrollPane(topics),new JScrollPane(article));
        split.setDividerLocation(246);
        split.setContinuousLayout(true);
        add(split);
        topics.addListSelectionListener(e->{
            Guide item=topics.getSelectedValue();
            if(item!=null) {
                article.setText(item.title+"\n\n"+item.body);
                article.setCaretPosition(0);
            }
        });
        search.getDocument().addDocumentListener(new DocumentListener(){
            public void insertUpdate(DocumentEvent e){ filter(); }
            public void removeUpdate(DocumentEvent e){ filter(); }
            public void changedUpdate(DocumentEvent e){ filter(); }
        });
        filter();
    }
    private void filter() {
        var matches=Guide.search(search.getText());
        topics.setListData(matches.toArray(Guide[]::new));
        if(matches.isEmpty()) article.setText("No matching topics. Try fewer words.");
        else { topics.setSelectedIndex(0); topics.ensureIndexIsVisible(0); }
    }
}

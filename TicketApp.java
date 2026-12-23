import com.google.gson.GsonBuilder;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;

/** CA cagrilarini listeler, secilenleri Jira'ya aktarir. */
public class TicketApp extends JFrame {

    private static final String JIRA_URL = env("JIRA_URL", "http://JIRA_ADRESINIZ");
    private static final String CA_URL = env("CA_URL", CATicketCsvExporter.DEFAULT_URL);

    /** Tabloda gosterilen CA alanlari (ilk kolon secim kutusu, son kolon sonuc). */
    private static final String[] SHOWN =
            {"ref_num", "summary", "priority.sym", "category.sym", "z_mysurum_id.sym", "open_date"};
    private static final int RESULT = SHOWN.length + 1;

    private final CATicketCsvExporter ca = new CATicketCsvExporter(CA_URL);
    private final JiraClient jira;
    private final String caUser;
    private final String caPassword;

    private List<Map<String, String>> tickets = new ArrayList<>();
    private boolean[] done = {}; // tamamen aktarilan satirlar

    private final DefaultTableModel model = new DefaultTableModel(
            new String[]{"Seç", "HelpDesk Id", "Konu", "Önem", "Modül adı", "Sürüm", "Açılış", "Sonuç"}, 0) {
        @Override
        public Class<?> getColumnClass(int column) {
            return column == 0 ? Boolean.class : String.class;
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column == 0 && !done[row];
        }
    };
    private final JTable table = new JTable(model);
    private final JLabel status = new JLabel(" ");
    private final JButton refresh = new JButton("Yenile");
    private final JButton selectAll = new JButton("Tümünü seç");
    private final JButton preview = new JButton("Önizle");
    private final JButton transfer = new JButton("Jira'ya Aktar");

    TicketApp(JiraClient jira, String caUser, String caPassword) {
        super("CA - Jira Aktarım");
        this.jira = jira;
        this.caUser = caUser;
        this.caPassword = caPassword;

        int[] widths = {40, 90, 380, 50, 150, 90, 140, 260};
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        table.setRowHeight(24);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        buttons.add(refresh);
        buttons.add(selectAll);
        buttons.add(preview);
        buttons.add(transfer);
        status.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        add(buttons, BorderLayout.NORTH);
        add(new JScrollPane(table), BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);

        refresh.addActionListener(e -> loadTickets());
        selectAll.addActionListener(e -> {
            for (int row = 0; row < model.getRowCount(); row++) {
                model.setValueAt(!done[row], row, 0);
            }
        });
        preview.addActionListener(e -> showPreview());
        transfer.addActionListener(e -> transferSelected());

        setSize(1200, 650);
        setLocationRelativeTo(null);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
    }

    // ---------------------------------------------------------------- Islemler

    void loadTickets() {
        run("Çağrılar alınıyor...", () -> {
            String sid = ca.login(caUser, caPassword);
            try {
                List<Map<String, String>> loaded = ca.selectTickets(sid);
                SwingUtilities.invokeLater(() -> showTickets(loaded));
            } finally {
                ca.logout(sid);
            }
        });
    }

    private void showTickets(List<Map<String, String>> loaded) {
        tickets = loaded;
        done = new boolean[loaded.size()];
        model.setRowCount(0);
        for (Map<String, String> ticket : loaded) {
            Object[] row = new Object[RESULT + 1];
            row[0] = false;
            for (int i = 0; i < SHOWN.length; i++) {
                row[i + 1] = CATicketCsvExporter.formatValue(SHOWN[i], ticket.get(SHOWN[i]));
            }
            row[RESULT] = "";
            model.addRow(row);
        }
        status.setText(loaded.size() + " çağrı listelendi."
                + (loaded.size() >= 250 ? " 250 sınırına ulaşıldı, kalanlar aktarım sonrası Yenile ile gelir." : ""));
    }

    private void showPreview() {
        StringBuilder text = new StringBuilder();
        for (int row : selectedRows()) {
            text.append("### ").append(tickets.get(row).get("ref_num")).append('\n');
            try {
                text.append(new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
                        .toJson(jira.buildIssue(tickets.get(row))));
            } catch (Exception e) {
                text.append("HATA: ").append(e.getMessage());
            }
            text.append("\n\n");
        }
        JTextArea area = new JTextArea(text.length() == 0 ? "Önce çağrı seçin." : text.toString(), 28, 80);
        area.setEditable(false);
        JOptionPane.showMessageDialog(this, new JScrollPane(area),
                "Önizleme (Jira'ya gönderilmedi)", JOptionPane.PLAIN_MESSAGE);
    }

    private void transferSelected() {
        List<Integer> rows = selectedRows();
        if (rows.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Önce çağrı seçin.");
            return;
        }
        int answer = JOptionPane.showConfirmDialog(this, rows.size() + " çağrı Jira'ya aktarılacak. Onaylıyor musunuz?",
                "Jira'ya Aktar", JOptionPane.YES_NO_OPTION);
        if (answer == JOptionPane.YES_OPTION) {
            transfer(rows);
        }
    }

    void transfer(List<Integer> rows) {
        run("Aktarılıyor...", () -> {
            String sid = ca.login(caUser, caPassword);
            int success = 0;
            try {
                for (int row : rows) {
                    success += transferOne(sid, row) ? 1 : 0;
                }
            } finally {
                ca.logout(sid);
            }
            String summary = success + " çağrı aktarıldı, " + (rows.size() - success) + " hatalı.";
            SwingUtilities.invokeLater(() -> status.setText(summary));
        });
    }

    private boolean transferOne(String sid, int row) {
        Map<String, String> ticket = tickets.get(row);
        String key = null;
        try {
            // Onceki denemede Jira kaydi acilip CA'ya yazilamadiysa ikinci kez acma.
            key = jira.findExisting(ticket.get("ref_num"));
            boolean existed = key != null;
            if (!existed) {
                key = jira.create(ticket);
            }
            ca.writeJiraKey(sid, ticket.get("Handle"), key);
            setResult(row, key + (existed ? " (Jira'da zaten vardı)" : " açıldı"), true);
            return true;
        } catch (Exception e) {
            setResult(row, key == null ? "HATA: " + e.getMessage()
                    : key + " Jira'da var, CA'ya yazılamadı: " + e.getMessage(), false);
            return false;
        }
    }

    // ---------------------------------------------------------------- Yardimcilar

    private void setResult(int row, String text, boolean finished) {
        SwingUtilities.invokeLater(() -> {
            model.setValueAt(text, row, RESULT);
            if (finished) {
                done[row] = true;
                model.setValueAt(false, row, 0);
            }
        });
    }

    private List<Integer> selectedRows() {
        List<Integer> rows = new ArrayList<>();
        for (int row = 0; row < model.getRowCount(); row++) {
            if (Boolean.TRUE.equals(model.getValueAt(row, 0))) {
                rows.add(row);
            }
        }
        return rows;
    }

    interface Task {
        void run() throws Exception;
    }

    /** Isi arka planda calistirir; bu sirada tablo ve dugmeler kapalidir. */
    private void run(String message, Task task) {
        setBusy(true);
        status.setText(message);
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                task.run();
                return null;
            }

            @Override
            protected void done() {
                setBusy(false);
                try {
                    get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException e) {
                    status.setText("İşlem tamamlanamadı.");
                    showError(TicketApp.this, e.getCause());
                }
            }
        }.execute();
    }

    private void setBusy(boolean busy) {
        for (JComponent component : new JComponent[]{refresh, selectAll, preview, transfer, table}) {
            component.setEnabled(!busy);
        }
    }

    private static void showError(java.awt.Component parent, Throwable error) {
        JTextArea area = new JTextArea(String.valueOf(error.getMessage()), 8, 60);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setEditable(false);
        JOptionPane.showMessageDialog(parent, new JScrollPane(area), "Hata", JOptionPane.ERROR_MESSAGE);
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isEmpty() ? fallback : value;
    }

    // ---------------------------------------------------------------- Giris

    public static void main(String[] args) {
        SwingUtilities.invokeLater(TicketApp::login);
    }

    private static void login() {
        JTextField caUser = new JTextField(18);
        JPasswordField caPassword = new JPasswordField(18);
        JCheckBox same = new JCheckBox("Jira için aynı hesabı kullan", true);
        JTextField jiraUser = new JTextField(18);
        JPasswordField jiraPassword = new JPasswordField(18);
        jiraUser.setEnabled(false);
        jiraPassword.setEnabled(false);
        same.addActionListener(e -> {
            jiraUser.setEnabled(!same.isSelected());
            jiraPassword.setEnabled(!same.isSelected());
        });

        JPanel form = new JPanel(new GridLayout(0, 2, 8, 8));
        form.add(new JLabel("CA kullanıcı adı"));
        form.add(caUser);
        form.add(new JLabel("CA şifre"));
        form.add(caPassword);
        form.add(new JLabel());
        form.add(same);
        form.add(new JLabel("Jira kullanıcı adı"));
        form.add(jiraUser);
        form.add(new JLabel("Jira şifre"));
        form.add(jiraPassword);

        while (JOptionPane.showConfirmDialog(null, form, "Giriş", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            String user = caUser.getText().trim();
            String password = new String(caPassword.getPassword());
            try {
                CATicketCsvExporter ca = new CATicketCsvExporter(CA_URL);
                ca.logout(ca.login(user, password));

                JiraClient jira = same.isSelected()
                        ? new JiraClient(JIRA_URL, user, password)
                        : new JiraClient(JIRA_URL, jiraUser.getText().trim(), new String(jiraPassword.getPassword()));
                jira.connect();

                TicketApp app = new TicketApp(jira, user, password);
                app.setVisible(true);
                app.loadTickets();
                return;
            } catch (Exception e) {
                showError(null, e);
            }
        }
    }
}

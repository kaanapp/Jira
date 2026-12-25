import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.FontUIResource;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/** Uygulamanin renkleri ve gorunumu. Renk degistirmek icin asagidaki sabitleri duzenle. */
final class Theme {

    static final Color DARK = new Color(0x0F3D4C);
    static final Color MAIN = new Color(0x167A86);
    static final Color ACCENT = new Color(0xC2560C);
    static final Color BACKGROUND = new Color(0xF3F6F8);
    static final Color LINE = new Color(0xD5DDE2);
    static final Color STRIPE = new Color(0xF7FAFB);
    static final Color SELECTED = new Color(0xDDF0F2);
    static final Color TEXT = new Color(0x22333B);
    static final Color GREEN = new Color(0x1E7B45);
    static final Color RED = new Color(0xB3261E);
    static final Color AMBER = new Color(0x8A5A00);

    private Theme() {
    }

    /** Yazi tipi ve genel renkler. Pencereler acilmadan once bir kez cagrilir. */
    static void install() {
        FontUIResource font = new FontUIResource("Segoe UI", Font.PLAIN, 14);
        for (String part : new String[]{"Label", "Button", "CheckBox", "TextField", "PasswordField", "TextArea",
                "Table", "TableHeader", "OptionPane", "OptionPane.message", "OptionPane.button", "ToolTip"}) {
            UIManager.put(part + (part.contains(".") ? "Font" : ".font"), font);
        }
        for (String part : new String[]{"Panel", "OptionPane", "CheckBox"}) {
            UIManager.put(part + ".background", BACKGROUND);
        }
        UIManager.put("Label.foreground", TEXT);
        UIManager.put("OptionPane.messageForeground", TEXT);
    }

    // ---------------------------------------------------------------- Ust ve alt bant

    /** Baslik ve canli sayaclar: listelenen, secilen, eklentili. */
    static JComponent header(JTable table) {
        JLabel title = new JLabel("CA - Jira Aktarım");
        title.setForeground(Color.WHITE);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 23f));
        JLabel subtitle = new JLabel("Aktarılmayı bekleyen çağrılar");
        subtitle.setForeground(new Color(0xD6EBEE));

        JPanel texts = new JPanel(new GridLayout(2, 1));
        texts.setOpaque(false);
        texts.add(title);
        texts.add(subtitle);

        Counter total = new Counter("Çağrı");
        Counter selected = new Counter("Seçili");
        Counter attached = new Counter("Eklentili");
        JPanel counters = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        counters.setOpaque(false);
        counters.add(total);
        counters.add(selected);
        counters.add(attached);

        table.getModel().addTableModelListener(e -> {
            int checked = 0;
            int files = 0;
            int fileColumn = table.getColumn("Ek").getModelIndex();
            for (int row = 0; row < table.getModel().getRowCount(); row++) {
                checked += Boolean.TRUE.equals(table.getModel().getValueAt(row, 0)) ? 1 : 0;
                files += String.valueOf(table.getModel().getValueAt(row, fileColumn)).startsWith("Var") ? 1 : 0;
            }
            total.set(table.getModel().getRowCount());
            selected.set(checked);
            attached.set(files);
            table.repaint(); // secilen satirin tamami renklensin
        });

        JPanel band = band();
        band.add(texts, BorderLayout.WEST);
        band.add(counters, BorderLayout.EAST);
        return band;
    }

    static JComponent footer(JLabel status, JProgressBar progress) {
        progress.setIndeterminate(true);
        progress.setVisible(false);
        progress.setBorderPainted(false);
        progress.setForeground(MAIN);
        progress.setPreferredSize(new Dimension(180, 8));

        JPanel right = new JPanel(new GridBagLayout());
        right.setOpaque(false);
        right.add(progress);

        JPanel bar = new JPanel(new BorderLayout());
        bar.setBackground(Color.WHITE);
        bar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, LINE), new EmptyBorder(9, 16, 9, 16)));
        bar.add(status, BorderLayout.CENTER);
        bar.add(right, BorderLayout.EAST);
        return bar;
    }

    /** Renk gecisli bant; sagda soluk halkalar cizer. */
    private static JPanel band() {
        JPanel band = new JPanel(new BorderLayout()) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = smooth(g);
                g2.setPaint(new GradientPaint(0, 0, DARK, getWidth(), 0, MAIN));
                g2.fillRect(0, 0, getWidth(), getHeight());
                g2.setColor(new Color(255, 255, 255, 22));
                g2.setStroke(new BasicStroke(16));
                int center = getWidth() * 55 / 100;
                g2.drawOval(center, -70, 170, 170);
                g2.drawOval(center + 110, 10, 130, 130);
                g2.dispose();
            }
        };
        band.setBorder(new EmptyBorder(16, 20, 16, 14));
        return band;
    }

    private static class Counter extends JPanel {
        private final JLabel number = new JLabel("0", SwingConstants.CENTER);

        Counter(String name) {
            super(new GridLayout(2, 1));
            setOpaque(false);
            setBorder(new EmptyBorder(5, 18, 7, 18));
            JLabel label = new JLabel(name, SwingConstants.CENTER);
            label.setForeground(Color.WHITE);
            label.setFont(label.getFont().deriveFont(12f));
            number.setForeground(Color.WHITE);
            number.setFont(number.getFont().deriveFont(Font.BOLD, 20f));
            add(number);
            add(label);
        }

        void set(int value) {
            number.setText(String.valueOf(value));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            g2.setColor(new Color(0, 0, 0, 55));
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), 14, 14);
            g2.dispose();
        }
    }

    // ---------------------------------------------------------------- Dugmeler

    static void button(JButton button, boolean primary) {
        button.setUI(new BasicButtonUI() {
            @Override
            public void paint(Graphics g, JComponent c) {
                ButtonModel state = ((AbstractButton) c).getModel();
                Color fill = primary ? ACCENT : Color.WHITE;
                if (!state.isEnabled()) {
                    fill = new Color(0xE3E8EB);
                } else if (state.isPressed() || state.isRollover()) {
                    fill = primary ? ACCENT.darker() : SELECTED;
                }
                Graphics2D g2 = smooth(g);
                g2.setColor(fill);
                g2.fillRoundRect(0, 0, c.getWidth() - 1, c.getHeight() - 1, 10, 10);
                if (!primary || c.isFocusOwner()) {
                    g2.setColor(c.isFocusOwner() ? DARK : LINE);
                    g2.drawRoundRect(0, 0, c.getWidth() - 1, c.getHeight() - 1, 10, 10);
                }
                g2.dispose();
                super.paint(g, c);
            }

            @Override
            protected void paintFocus(Graphics g, AbstractButton b, Rectangle v, Rectangle t, Rectangle i) {
                // odak cercevesi paint icinde ciziliyor
            }
        });
        button.setForeground(primary ? Color.WHITE : DARK);
        button.setFont(button.getFont().deriveFont(Font.BOLD));
        button.setBorder(new EmptyBorder(9, 18, 9, 18));
        button.setOpaque(false);
        button.setRolloverEnabled(true);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
    }

    // ---------------------------------------------------------------- Tablo

    static JScrollPane scroll(JTable table) {
        JScrollPane pane = new JScrollPane(table);
        pane.getViewport().setBackground(Color.WHITE);
        pane.setBackground(BACKGROUND);
        pane.setBorder(BorderFactory.createCompoundBorder(
                new EmptyBorder(0, 14, 14, 14), BorderFactory.createLineBorder(LINE)));
        return pane;
    }

    static void table(JTable table) {
        table.setRowHeight(34);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.setFillsViewportHeight(true);
        table.setBackground(Color.WHITE);
        table.setDefaultRenderer(String.class, new CellRenderer());

        JCheckBox box = new JCheckBox();
        box.setHorizontalAlignment(SwingConstants.CENTER);
        table.setDefaultRenderer(Boolean.class, (t, value, selected, focus, row, column) -> {
            box.setSelected(Boolean.TRUE.equals(value));
            box.setBackground(rowColor(t, row));
            return box;
        });

        TableCellRenderer headerRenderer = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean selected,
                                                           boolean focus, int row, int column) {
                super.getTableCellRendererComponent(t, value, false, false, row, column);
                setBackground(new Color(0xE4ECEF));
                setForeground(DARK);
                setFont(t.getFont().deriveFont(Font.BOLD));
                setBorder(new EmptyBorder(0, 10, 0, 10));
                return this;
            }
        };
        table.getTableHeader().setDefaultRenderer(headerRenderer);
        table.getTableHeader().setPreferredSize(new Dimension(0, 36));
        table.getTableHeader().setReorderingAllowed(false);

        // Satirin uzerine gelince kesilen metnin tamami gorunur.
        table.addMouseMotionListener(new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                int row = table.rowAtPoint(e.getPoint());
                int column = table.columnAtPoint(e.getPoint());
                Object value = row < 0 || column < 1 ? null : table.getValueAt(row, column);
                table.setToolTipText(value == null || value.toString().isEmpty() ? null : value.toString());
            }
        });
    }

    private static Color rowColor(JTable table, int row) {
        if (Boolean.TRUE.equals(table.getValueAt(row, 0))) {
            return SELECTED;
        }
        return row % 2 == 0 ? Color.WHITE : STRIPE;
    }

    private static class CellRenderer extends DefaultTableCellRenderer {
        private Color badge;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value, false, false, row, column);
            String text = value == null ? "" : value.toString();
            String name = table.getColumnName(column);
            badge = null;
            setBackground(rowColor(table, row));
            setForeground(TEXT);
            setBorder(new EmptyBorder(0, 10, 0, 10));
            setHorizontalAlignment(LEFT);

            if ("Önem".equals(name)) {          // CA: 1 dusuk, 3 yuksek
                badge = "3".equals(text) ? RED : "2".equals(text) ? AMBER : "1".equals(text) ? GREEN : null;
            } else if ("Ek".equals(name)) {
                badge = text.startsWith("Var") ? ACCENT : null;
            } else if ("Sonuç".equals(name) && !text.isEmpty()) {
                boolean error = text.startsWith("HATA") || text.contains("yazılamadı");
                setForeground(error ? RED : text.contains("EKLERİ") ? AMBER : GREEN);
                setFont(getFont().deriveFont(Font.BOLD));
            }
            if (badge != null) {
                setForeground(Color.WHITE);
                setFont(getFont().deriveFont(Font.BOLD));
                setHorizontalAlignment(CENTER);
                setBorder(null);
            }
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (badge == null) {
                super.paintComponent(g);
                return;
            }
            Graphics2D g2 = smooth(g);
            g2.setColor(getBackground());
            g2.fillRect(0, 0, getWidth(), getHeight());
            int width = Math.min(getWidth() - 8, getFontMetrics(getFont()).stringWidth(getText()) + 20);
            g2.setColor(badge);
            g2.fillRoundRect((getWidth() - width) / 2, 6, width, getHeight() - 12, 14, 14);
            g2.dispose();
            setOpaque(false);
            super.paintComponent(g);
            setOpaque(true);
        }
    }

    // ---------------------------------------------------------------- Giris

    /** Giris penceresini gosterir; "Giriş yap" secilirse true doner. */
    static boolean login(JPanel form) {
        JLabel title = new JLabel("CA - Jira Aktarım");
        title.setForeground(Color.WHITE);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 20f));
        JPanel band = band();
        band.add(title, BorderLayout.WEST);

        form.setBorder(new EmptyBorder(18, 6, 8, 6));
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(band, BorderLayout.NORTH);
        panel.add(form, BorderLayout.CENTER);

        Object[] options = {"Giriş yap", "Vazgeç"};
        return JOptionPane.showOptionDialog(null, panel, "Giriş", JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, options, options[0]) == 0;
    }

    /** src icindeki ca-jira.png; dosya yoksa varsayilan simge kullanilir. */
    static Image icon() {
        java.net.URL url = Theme.class.getResource("/ca-jira.png");
        return url == null ? null : new ImageIcon(url).getImage();
    }

    private static Graphics2D smooth(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        return g2;
    }
}

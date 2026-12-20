import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.io.*;
import java.nio.file.*;

import java.util.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

// ================= ACCOUNT CLASS =================

abstract class Account implements Serializable {
    private static final long serialVersionUID = 1L;

    private int accountNumber;
    private int pin; // Legacy field, cleared when migrated
    private String holderName;
    private byte[] salt, pinHash;
    protected double balance;

    private ArrayList<Transaction> transactions;

    public Account(int accountNumber, int pin, double balance) {
        this.accountNumber = accountNumber;
        changePin(pin);
        this.balance = balance;
        transactions = new ArrayList<>();
    }

    public int getAccountNumber() {
        return accountNumber;
    }

    public boolean checkPin(int enteredPin) {
        return pinHash == null ? pin == enteredPin : java.security.MessageDigest.isEqual(pinHash, hashPin(enteredPin, salt));
    }

    public void changePin(int newPin) {
        salt = new byte[16];
        new java.security.SecureRandom().nextBytes(salt);
        pinHash = hashPin(newPin, salt);
        pin = 0;
    }

    private static byte[] hashPin(int value, byte[] salt) {
        javax.crypto.spec.PBEKeySpec spec = new javax.crypto.spec.PBEKeySpec(Integer.toString(value).toCharArray(), salt, 120000, 256);
        try { return javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        catch (java.security.GeneralSecurityException ex) { throw new IllegalStateException("PIN protection unavailable", ex); }
        finally { spec.clearPassword(); }
    }
    public boolean migratePin() { if (pinHash != null) return false; changePin(pin); return true; }
    public String getHolderName() { return holderName == null ? "Account holder" : holderName; }
    public void setHolderName(String name) { holderName = name; }

    public double getBalance() {
        return balance;
    }

    public void deposit(double amount) {
        if (Double.isFinite(amount) && amount > 0 && Double.isFinite(balance + amount)) {
            balance += amount;
            addTransaction("Deposit", amount);
        }
    }

    public void addTransaction(String type, double amount) {
        transactions.add(new Transaction(type, amount));
    }

    public void replaceLastTransfer(double amount) {
        transactions.remove(transactions.size() - 1);
        addTransaction("Transfer Sent", amount);
    }

    public ArrayList<Transaction> getTransactions() { return new ArrayList<>(transactions); }

    public void showTransactions() {
        if (transactions.isEmpty()) {
            System.out.println("No transactions found.");
            return;
        }

        for (Transaction t : transactions) {
            System.out.println(t);
        }
    }

    public abstract boolean withdraw(double amount);

    public abstract String getAccountType();
}


// ================= SAVINGS ACCOUNT =================

class SavingsAccount extends Account {
    private static final long serialVersionUID = 1L;

    public SavingsAccount(int accountNumber, int pin, double balance) {
        super(accountNumber, pin, balance);
    }

    @Override
    public boolean withdraw(double amount) {

        if (Double.isFinite(amount) && amount > 0 && amount <= balance) {
            balance -= amount;
            addTransaction("Withdrawal", amount);
            return true;
        }

        return false;
    }

    @Override
    public String getAccountType() {
        return "Savings Account";
    }
}


// ================= CURRENT ACCOUNT =================

class CurrentAccount extends Account {
    private static final long serialVersionUID = 1L;

    private final double overdraftLimit = 5000;

    public CurrentAccount(int accountNumber, int pin, double balance) {
        super(accountNumber, pin, balance);
    }

    @Override
    public boolean withdraw(double amount) {

        if (Double.isFinite(amount) && amount > 0 && amount <= balance + overdraftLimit) {
            balance -= amount;
            addTransaction("Withdrawal", amount);
            return true;
        }

        return false;
    }

    @Override
    public String getAccountType() {
        return "Current Account";
    }
}


// ================= TRANSACTION CLASS =================

class Transaction implements Serializable {
    private static final long serialVersionUID = 1L;

    private String type;
    private double amount;
    private String date;

    public Transaction(String type, double amount) {

        this.type = type;
        this.amount = amount;

        DateTimeFormatter formatter =
                DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss");

        date = LocalDateTime.now().format(formatter);
    }

    public String getType() { return type; }
    public double getAmount() { return amount; }
    public String getDate() { return date; }

    @Override
    public String toString() {
        return type + " | Rs. " + amount + " | " + date;
    }
}


// ================= BANK CLASS =================

class Bank {

    private HashMap<Integer, Account> accounts;

    // Store records in a stable location, independent of the IDE working folder.
    private final Path dataFile = Paths.get(System.getProperty("user.home"), "NOVA_ATM", "accounts.dat");

    @SuppressWarnings("unchecked")
    public Bank() {
        if (Files.exists(dataFile)) {
            try (ObjectInputStream in = new ObjectInputStream(Files.newInputStream(dataFile))) {
                accounts = (HashMap<Integer, Account>) in.readObject();
            } catch (IOException | ClassNotFoundException | ClassCastException ex) {
                throw new IllegalStateException("Cannot load saved records: " + dataFile + " (" + ex + ")", ex);
            }
            // Close the input stream before replacing the data file.
            boolean changed = false;
            for (Account a : accounts.values()) changed |= a.migratePin();
            if (changed) save();
            return;
        }
        accounts = new HashMap<>();

        save();
    }

    public Account register(String name, String type, int pin, double opening) {
        if (name == null || name.trim().isEmpty() || name.trim().length() > 80 || pin < 1000 || pin > 9999 || !Double.isFinite(opening) || opening < 0)
            throw new IllegalArgumentException("Invalid registration details.");
        if (!type.equals("Savings Account") && !type.equals("Current Account")) throw new IllegalArgumentException("Invalid account type.");
        int number = 1003;
        while (accounts.containsKey(number)) number++;
        Account a = type.equals("Savings Account") ? new SavingsAccount(number, pin, 0) : new CurrentAccount(number, pin, 0);
        a.setHolderName(name.trim());
        if (opening > 0) a.deposit(opening);
        accounts.put(number, a);
        try { save(); } catch (IllegalStateException ex) { accounts.remove(number); throw ex; }
        return a;
    }

    public void save() {
        try {
            Files.createDirectories(dataFile.getParent());
            Path temp = dataFile.resolveSibling("accounts.tmp");
            try (ObjectOutputStream out = new ObjectOutputStream(Files.newOutputStream(temp))) {
                out.writeObject(accounts);
            }
            // Replace only after all file streams have been closed.
            Files.move(temp, dataFile, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            throw new IllegalStateException("Could not save records: " + dataFile + " (" + ex + ")", ex);
        }
    }
    public String storageLocation() { return dataFile.toString(); }

    public Account login(int accountNumber, int pin) {

        Account account = accounts.get(accountNumber);

        if (account != null && account.checkPin(pin)) {
            return account;
        }

        return null;
    }

    public boolean transfer(Account sender,
                            int receiverNumber,
                            double amount) {

        Account receiver = accounts.get(receiverNumber);

        if (receiver == null || sender == receiver || !Double.isFinite(amount) || amount <= 0 || !Double.isFinite(receiver.getBalance() + amount)) {
            return false;
        }

        if (sender.withdraw(amount)) {

            receiver.balance += amount;
            sender.replaceLastTransfer(amount);

            receiver.addTransaction("Transfer Received", amount);

            return true;
        }

        return false;
    }
}


// ================= GUI AND ENTRY POINT =================
public class Main extends JFrame {
    private final Bank bank = new Bank();
    private Account account;
    private final Color navy = new Color(16, 32, 53);
    private final Color green = new Color(0, 122, 105);
    private final Color paper = new Color(239, 244, 248);
    private final Color ink = new Color(23, 40, 61);
    private JPanel body;
    private JLabel balanceLabel, status;
    private DefaultTableModel model;

    public Main() {
        super("NOVA ATM | Banking Simulator");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(850, 580));
        setSize(1000, 680);
        setLocationRelativeTo(null);
        loginScreen();
    }
    private JLabel label(String text, int size, Color color) {
        JLabel l = new JLabel(text);
        l.setFont(new Font("SansSerif", Font.BOLD, size));
        l.setForeground(color);
        return l;
    }
    private JPanel panel(Color c, LayoutManager layout) {
        JPanel p = new JPanel(layout); p.setBackground(c); return p;
    }
    private JButton button(String text, Color c, Runnable action) {
        JButton b = new JButton(text);
        b.setFont(new Font("SansSerif", Font.BOLD, 15));
        b.setBackground(c); b.setForeground(Color.WHITE);
        b.setFocusPainted(false); b.setBorderPainted(false); b.setOpaque(true);
        b.setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.addActionListener(e -> action.run()); return b;
    }
    private void install(JPanel p) { setContentPane(p); revalidate(); repaint(); }
    private void loginScreen() {
        JPanel root = panel(paper, new GridLayout(1, 2));
        JPanel brand = panel(navy, new GridBagLayout());
        JLabel brandText = label("<html>NOVA / ATM<br><br><span style='font-size:15px'>Your money. Your control.<br>Digital banking simulator</span></html>", 38, Color.WHITE);
        brand.add(brandText); root.add(brand);
        JPanel right = panel(paper, new GridBagLayout());
        JPanel form = panel(Color.WHITE, new GridLayout(0, 1, 0, 12));
        form.setBorder(BorderFactory.createEmptyBorder(30, 35, 30, 35));
        JTextField number = new JTextField(20); JPasswordField pin = new JPasswordField(20);
        form.add(label("Welcome back", 28, ink));
        form.add(label("Sign in to your account", 15, green));
        form.add(label("Account number", 14, ink)); form.add(number);
        form.add(label("Four-digit PIN", 14, ink)); form.add(pin);
        JLabel message = label(" ", 13, new Color(165, 40, 50));
        JButton signIn = button("SIGN IN", green, () -> {
            try {
                String entered = new String(pin.getPassword());
                if (!entered.matches("[1-9][0-9]{3}")) throw new NumberFormatException();
                account = bank.login(Integer.parseInt(number.getText().trim()), Integer.parseInt(entered));
                if (account == null) message.setText("Invalid account number or PIN.");
                else dashboard();
            } catch (NumberFormatException ex) { message.setText("Enter a valid account number and PIN."); }
        });
        form.add(signIn); form.add(message);
        form.add(button("CREATE NEW ACCOUNT", navy, this::signupScreen));
        right.add(form); root.add(right); install(root); getRootPane().setDefaultButton(signIn);
    }
    // Registration uses the same persistent bank as the login screen.
    private void signupScreen() {
        JPanel root = panel(paper, new GridBagLayout());
        JPanel form = panel(Color.WHITE, new BorderLayout(0, 14));
        form.setBorder(BorderFactory.createEmptyBorder(22, 32, 22, 32));
        form.add(label("Open a new account", 27, ink), BorderLayout.NORTH);
        JPanel fields = panel(Color.WHITE, new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.fill = GridBagConstraints.HORIZONTAL; c.weightx = 1; c.insets = new Insets(6, 5, 6, 5);
        JTextField name = new JTextField(24);
        JComboBox<String> type = new JComboBox<>(new String[]{"Savings Account", "Current Account"});
        JTextField opening = new JTextField("0", 24);
        JPasswordField pin = new JPasswordField(24), confirm = new JPasswordField(24);
        String[] labels = {"Full name", "Account type", "Initial deposit (PKR)", "Create four-digit PIN", "Confirm PIN"};
        JComponent[] inputs = {name, type, opening, pin, confirm};
        for (int i = 0; i < labels.length; i++) {
            c.gridy = i; c.gridx = 0; fields.add(label(labels[i], 14, ink), c);
            c.gridx = 1; fields.add(inputs[i], c);
        }
        form.add(fields, BorderLayout.CENTER);
        JPanel actions = panel(Color.WHITE, new GridLayout(0, 1, 0, 8));
        JLabel message = label("Choose a private PIN (1000-9999).", 13, green);
        JButton create = button("CREATE ACCOUNT", green, () -> {
            String p = new String(pin.getPassword());
            String q = new String(confirm.getPassword());
            try {
                if (name.getText().trim().isEmpty()) throw new IllegalArgumentException("Enter your full name.");
                if (!p.matches("[1-9][0-9]{3}")) throw new IllegalArgumentException("PIN must be four digits (1000-9999).");
                if (!p.equals(q)) throw new IllegalArgumentException("PINs do not match.");
                double initial = Double.parseDouble(opening.getText().trim());
                Account created = bank.register(name.getText(), (String) type.getSelectedItem(), Integer.parseInt(p), initial);
                JOptionPane.showMessageDialog(this, "Account created successfully!\nYour account number: " + created.getAccountNumber() + "\nRemember this number and your private PIN.", "Registration complete", JOptionPane.INFORMATION_MESSAGE);
                loginScreen();
            } catch (NumberFormatException ex) { message.setText("Enter a valid initial deposit."); }
            catch (IllegalArgumentException ex) { message.setText(ex.getMessage()); }
            catch (IllegalStateException ex) { error(ex.getMessage()); }
        });
        actions.add(message); actions.add(create); actions.add(button("BACK TO SIGN IN", navy, this::loginScreen));
        form.add(actions, BorderLayout.SOUTH); root.add(form); install(root); getRootPane().setDefaultButton(create);
    }
    private void dashboard() {
        JPanel root = panel(paper, new BorderLayout());
        JPanel side = panel(navy, new BorderLayout());
        JPanel nav = panel(navy, new GridLayout(0, 1, 0, 9));
        side.setBorder(BorderFactory.createEmptyBorder(22, 14, 22, 14));
        side.setPreferredSize(new Dimension(215, 0));
        nav.add(label("NOVA / ATM", 25, Color.WHITE));
        nav.add(button("Overview", green, () -> refresh("Balance refreshed.")));
        nav.add(button("Deposit money", navy, () -> moneyAction(true)));
        nav.add(button("Withdraw cash", navy, () -> moneyAction(false)));
        nav.add(button("Transfer funds", navy, this::transfer));
        nav.add(button("Transaction history", navy, () -> refresh("Transaction history updated.")));
        nav.add(button("Change PIN", navy, this::changePin));
        side.add(nav, BorderLayout.NORTH);
        JPanel bottom = panel(navy, new GridLayout(0, 1, 0, 8));
        bottom.add(button("Saved records", navy, () -> JOptionPane.showMessageDialog(this, bank.storageLocation(), "Data file", JOptionPane.INFORMATION_MESSAGE)));
        bottom.add(button("Sign out", new Color(155, 55, 65), () -> { account = null; loginScreen(); }));
        side.add(bottom, BorderLayout.SOUTH);
        root.add(side, BorderLayout.WEST);
        body = panel(paper, new BorderLayout(0, 16));
        body.setBorder(BorderFactory.createEmptyBorder(25, 28, 25, 28));
        JPanel top = panel(paper, new BorderLayout(0, 14));
        JPanel heading = panel(paper, new GridLayout(0, 1, 0, 5));
        heading.add(label("Your banking dashboard", 28, ink));
        heading.add(label(account.getHolderName()+"  |  "+account.getAccountType()+"  |  Account #"+account.getAccountNumber(), 15, ink));
        top.add(heading, BorderLayout.NORTH);
        JPanel card = panel(green, new GridLayout(0, 1, 0, 8));
        card.setBorder(BorderFactory.createEmptyBorder(22, 24, 22, 24));
        card.add(label("AVAILABLE BALANCE", 14, Color.WHITE));
        balanceLabel = label("", 38, Color.WHITE); card.add(balanceLabel);
        card.add(label("PKR  /  Pakistani Rupee", 13, Color.WHITE)); top.add(card, BorderLayout.CENTER);
        JPanel quick = panel(paper, new GridLayout(1, 3, 10, 0));
        quick.add(button("+ Deposit", green, () -> moneyAction(true)));
        quick.add(button("Withdraw", navy, () -> moneyAction(false)));
        quick.add(button("Transfer", navy, this::transfer)); top.add(quick, BorderLayout.SOUTH);
        body.add(top, BorderLayout.NORTH);
        JPanel history = panel(Color.WHITE, new BorderLayout(0, 10));
        history.setBorder(BorderFactory.createEmptyBorder(14, 15, 14, 15));
        history.add(label("Transaction history", 19, ink), BorderLayout.NORTH);
        model = new DefaultTableModel(new String[]{"Type", "Amount (PKR)", "Date / Time"}, 0) {
            public boolean isCellEditable(int r, int c) { return false; }
        };
        JTable table = new JTable(model); table.setRowHeight(30); table.setFont(new Font("SansSerif", Font.PLAIN, 13));
        table.setPreferredScrollableViewportSize(new Dimension(450, 140)); table.setFillsViewportHeight(true); table.getTableHeader().setReorderingAllowed(false);
        history.add(new JScrollPane(table), BorderLayout.CENTER); body.add(history, BorderLayout.CENTER);
        status = label("", 14, green); body.add(status, BorderLayout.SOUTH);
        root.add(body, BorderLayout.CENTER); install(root); getRootPane().setDefaultButton(null); refresh("Signed in successfully.");
    }
    private void refresh(String message) {
        balanceLabel.setText(String.format("Rs. %,.2f", account.getBalance()));
        model.setRowCount(0);
        ArrayList<Transaction> list = account.getTransactions();
        for (int i = list.size()-1; i >= 0; i--) {
            Transaction t = list.get(i);
            model.addRow(new Object[]{t.getType(), String.format("%,.2f", t.getAmount()), t.getDate()});
        }
        status.setText(message);
    }
    private void saveAndRefresh(String message) {
        try { bank.save(); refresh(message + " Records saved."); }
        catch (IllegalStateException ex) {
            refresh("WARNING: Changes are not saved.");
            error(ex.getMessage());
        }
    }
    private double amount(String text) {
        double n = Double.parseDouble(text.trim());
        if (!Double.isFinite(n) || n <= 0) throw new NumberFormatException();
        return n;
    }
    private void error(String text) { JOptionPane.showMessageDialog(this, text, "ATM notice", JOptionPane.WARNING_MESSAGE); }
    private void moneyAction(boolean deposit) {
        String text = JOptionPane.showInputDialog(this, "Enter amount in PKR:", deposit ? "Deposit" : "Withdrawal", JOptionPane.PLAIN_MESSAGE);
        if (text == null) return;
        try {
            double n = amount(text);
            if (deposit) {
                if (!Double.isFinite(account.getBalance()+n)) { error("Amount too large."); return; }
                account.deposit(n); saveAndRefresh("Deposit successful.");
            } else if (account.withdraw(n)) saveAndRefresh("Withdrawal successful.");
            else error("Insufficient balance.");
        } catch (NumberFormatException ex) { error("Enter a valid positive amount."); }
    }
    private void transfer() {
        JTextField receiver = new JTextField(); JTextField value = new JTextField();
        Object[] fields = {"Receiver account number", receiver, "Amount in PKR", value};
        if (JOptionPane.showConfirmDialog(this, fields, "Transfer funds", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        try {
            if (bank.transfer(account, Integer.parseInt(receiver.getText().trim()), amount(value.getText()))) saveAndRefresh("Transfer successful.");
            else error("Transfer failed. Check receiver and balance.");
        } catch (NumberFormatException ex) { error("Enter valid receiver and amount."); }
    }
    private void changePin() {
        JPasswordField oldPin = new JPasswordField(); JPasswordField newPin = new JPasswordField();
        Object[] fields = {"Current PIN", oldPin, "New four-digit PIN", newPin};
        if (JOptionPane.showConfirmDialog(this, fields, "Change PIN", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        try {
            if (!account.checkPin(Integer.parseInt(new String(oldPin.getPassword())))) { error("Current PIN is incorrect."); return; }
            String p = new String(newPin.getPassword());
            if (!p.matches("[1-9][0-9]{3}")) { error("PIN must be four digits (1000-9999)."); return; }
            account.changePin(Integer.parseInt(p)); saveAndRefresh("PIN changed successfully.");
        } catch (NumberFormatException ex) { error("Invalid PIN."); }
    }
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try { new Main().setVisible(true); }
            catch (IllegalStateException ex) { JOptionPane.showMessageDialog(null, ex.getMessage(), "Storage error", JOptionPane.ERROR_MESSAGE); }
        });
    }
}

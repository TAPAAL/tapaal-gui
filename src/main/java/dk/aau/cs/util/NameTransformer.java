package dk.aau.cs.util;

import java.util.List;
import java.util.concurrent.Callable;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

import pipe.gui.TAPAALGUI;

public class NameTransformer {
    public static final String RENAMED_NOTICE = "Some names were incompatible with TAPAAL, and have been transformed to the pattern [a-zA-Z][_a-zA-Z0-9]*";
    /** Where this thread's notices go instead of a dialog, or null. */
    private static final ThreadLocal<List<String>> COLLECTED = new ThreadLocal<>();
    private boolean hasConformed = false;

    /**
     * Runs {@code task} (e.g. loading a net) on this thread with the notice about transformed names added to
     * {@code notices} instead of shown in a dialog.
     */
    public static <T> T collectingNotices(List<String> notices, Callable<T> task) throws Exception {
        List<String> before = COLLECTED.get();
        COLLECTED.set(notices);
        try {
            return task.call();
        } finally {
            COLLECTED.set(before);
        }
    }

    /**
     * Transforms a string to the following regex pattern:
     * {@code [a-zA-Z][_a-zA-Z0-9]*}
     */
    public String transform(String name) {
        String transformedName = name;

        transformedName = transformedName.replaceAll("\\s+|-", "_");
        transformedName = transformedName.replace("*", "star");
        transformedName = transformedName.replace("/", "slash");
        transformedName = transformedName.replace("+", "plus");
        transformedName = transformedName.replace("-", "minus");
    
        Require.that(transformedName.matches("[a-zA-Z][_a-zA-Z0-9]*"), "Name: " + name + " does not obey the regex pattern [a-zA-Z][_a-zA-Z0-9]*, and could not be transformed automatically");

        // Displays warning only once for a instance
        if (!hasConformed && !transformedName.equals(name)) {
            hasConformed = true;
            List<String> notices = COLLECTED.get();
            if (notices != null) {
                if (!notices.contains(RENAMED_NOTICE)) notices.add(RENAMED_NOTICE);
                return transformedName;
            }
            SwingUtilities.invokeLater(() -> {
                StringBuilder message = new StringBuilder();
                    message.append("Some names were incompatible with TAPAAL, and have\n");
                    message.append("been transformed to the pattern [a-zA-Z][_a-zA-Z0-9]*");
                    JOptionPane.showMessageDialog(
                        TAPAALGUI.getApp(),
                        message.toString(),
                        "Warning",
                        JOptionPane.WARNING_MESSAGE);
            });
        }
        
        return transformedName;
    }
}

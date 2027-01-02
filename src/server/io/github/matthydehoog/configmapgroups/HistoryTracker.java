package io.github.matthydehoog.configmapgroups;

import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.mirth.connect.server.controllers.ConfigurationController;
import com.mirth.connect.util.ConfigurationProperty;

/**
 * Watches the configuration map of the running server for {@link ConfigMapHistory}.
 *
 * The engine doesn't tell plugins when the map changes. {@link HistoryFilter} sees every API call
 * that can change it, and knows the user. For everything else, such as a script, the map is
 * checked every few seconds; the user is then not known. The check is cheap: the engine makes a
 * new map object for every change, so usually only two references are compared.
 */
final class HistoryTracker {

    private static final Logger logger = LogManager.getLogger(HistoryTracker.class);

    /** Not the plugin's own name: those properties are replaced on every save, and are in server backups. */
    static final String CATEGORY = ConfigMapGroupsServletInterface.PLUGIN_NAME + " History";

    private static final int CHECK_SECONDS = 10;
    private static final long MAX_CALL_MILLIS = TimeUnit.HOURS.toMillis(1);

    private static volatile HistoryTracker instance;

    private final ConfigurationController configuration = ConfigurationController.getInstance();
    private final ConfigMapHistory history = new ConfigMapHistory(new ServerStore());
    /** Stores the changes one by one, so that a save doesn't wait for the database. */
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "Configuration Map Groups History");
        thread.setDaemon(true);
        return thread;
    });
    /** API calls that are changing the map right now, with the time they started. */
    private final Map<Object, Long> calls = new ConcurrentHashMap<Object, Long>();
    /** The engine's map object at the last check. */
    private Map<String, String> seen;

    static void startTracking() {
        stopTracking();
        HistoryTracker tracker = new HistoryTracker();
        tracker.start();
        instance = tracker;
    }

    static void stopTracking() {
        HistoryTracker tracker = instance;
        instance = null;
        if (tracker != null) {
            tracker.stop();
        }
    }

    /** The running tracker, or null when the plugin isn't started. */
    static HistoryTracker getInstance() {
        return instance;
    }

    private void start() {
        seen = configuration.getConfigurationMap();
        final Map<String, ConfigurationProperty> map = readMap();
        final Map<String, String> groups = groups();
        submit(() -> history.start(map, groups, System.currentTimeMillis()));
        executor.scheduleWithFixedDelay(() -> guard(this::checkOthers), CHECK_SECONDS, CHECK_SECONDS, TimeUnit.SECONDS);
        executor.scheduleWithFixedDelay(() -> guard(() -> history.prune(System.currentTimeMillis())), 1, 1, TimeUnit.HOURS);
    }

    private void stop() {
        guard(this::checkOthers);
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                logger.warn("The configuration map history was not completely stored before the server stopped.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** An API call that can change the map starts. Returns what to pass to {@link #callEnded}. */
    Object callStarted() {
        // What a script changed before this call isn't this user's change.
        guard(this::checkOthers);
        Object call = new Object();
        calls.put(call, System.currentTimeMillis());
        return call;
    }

    /** The call is done, and this user can have changed the map with it. */
    void callEnded(Object call, String user, ConfigMapHistory.Source source) {
        guard(() -> check(user, source));
        calls.remove(call);
    }

    /** The call was not allowed, so it changed nothing. */
    void callRefused(Object call) {
        calls.remove(call);
    }

    /** Looks for changes that were not made through the API. */
    private void checkOthers() {
        long now = System.currentTimeMillis();
        // A change that is visible while a call runs is most likely from that call, which reports it itself.
        calls.values().removeIf(started -> now - started > MAX_CALL_MILLIS);
        if (calls.isEmpty()) {
            check(null, ConfigMapHistory.Source.OTHER);
        }
    }

    /** Synchronized, so that the history gets the states of the map in the order they were read. */
    private synchronized void check(String user, ConfigMapHistory.Source source) {
        Map<String, String> current = configuration.getConfigurationMap();
        if (current == seen) {
            return;
        }
        Map<String, ConfigurationProperty> map = readMap();
        // Read now: the tab saves the groups right after the map, without the removed entries.
        Map<String, String> groups = groups();
        long now = System.currentTimeMillis();
        submit(() -> history.observe(map, groups, user, source, now));
        // Read before the copy: a change in between is then found at the next check.
        seen = current;
    }

    private Map<String, ConfigurationProperty> readMap() {
        try {
            return configuration.getConfigurationProperties();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, String> groups() {
        return GroupLayout.readLenient(configuration.getPropertiesForGroup(ConfigMapGroupsServletInterface.PLUGIN_NAME)).getAssignments();
    }

    private void submit(Runnable task) {
        executor.execute(() -> guard(task));
    }

    /** The history must never get in the way of a save, or stop because of one error. */
    private static void guard(Runnable task) {
        try {
            task.run();
        } catch (Throwable t) {
            logger.error("Error while updating the configuration map history", t);
        }
    }

    // ------------------------------------------------------------------ for the servlet

    String read() throws Exception {
        guard(this::checkOthers);
        return result(executor.submit(() -> history.read(System.currentTimeMillis())));
    }

    void setDays(int days) throws Exception {
        guard(this::checkOthers);
        result(withMap(map -> history.setDays(days, map, System.currentTimeMillis())));
    }

    void clear() throws Exception {
        guard(this::checkOthers);
        result(withMap(map -> history.clear(map, System.currentTimeMillis())));
    }

    /** Synchronized for the same reason as check. */
    private synchronized Future<?> withMap(Consumer<Map<String, ConfigurationProperty>> task) {
        Map<String, ConfigurationProperty> map = readMap();
        return executor.submit(() -> task.accept(map));
    }

    private static <T> T result(Future<T> future) throws Exception {
        try {
            return future.get(60, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
        }
    }

    /** Rows in the engine's CONFIGURATION table, encrypted with the engine's key. */
    private final class ServerStore implements ConfigMapHistory.Store {
        @Override
        public Properties load() {
            Properties properties = configuration.getPropertiesForGroup(CATEGORY);
            return properties == null ? new Properties() : properties;
        }

        @Override
        public void save(String name, String value) {
            configuration.saveProperty(CATEGORY, name, value);
        }

        @Override
        public void remove(String name) {
            configuration.removeProperty(CATEGORY, name);
        }

        @Override
        public String encrypt(String text) throws Exception {
            return configuration.getEncryptor().encrypt(text);
        }

        @Override
        public String decrypt(String text) throws Exception {
            return configuration.getEncryptor().decrypt(text);
        }
    }
}

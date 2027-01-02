package io.github.matthydehoog.configmapgroups;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.SecurityContext;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mirth.connect.client.core.ControllerException;
import com.mirth.connect.client.core.api.MirthApiException;
import com.mirth.connect.model.Channel;
import com.mirth.connect.model.ServerSettings;
import com.mirth.connect.model.alert.AlertModel;
import com.mirth.connect.model.codetemplates.CodeTemplate;
import com.mirth.connect.model.codetemplates.CodeTemplateLibrary;
import com.mirth.connect.model.converters.ObjectXMLSerializer;
import com.mirth.connect.server.api.MirthServlet;
import com.mirth.connect.server.controllers.AlertController;
import com.mirth.connect.server.controllers.ChannelController;
import com.mirth.connect.server.controllers.CodeTemplateController;
import com.mirth.connect.server.controllers.ConfigurationController;
import com.mirth.connect.server.controllers.ScriptController;
import com.mirth.connect.util.ConfigurationProperty;

/** Server side of {@link ConfigMapGroupsServletInterface}. */
public class ConfigMapGroupsServlet extends MirthServlet implements ConfigMapGroupsServletInterface {

    private static final Logger logger = LogManager.getLogger(ConfigMapGroupsServlet.class);

    public ConfigMapGroupsServlet(@Context HttpServletRequest request, @Context SecurityContext sc) {
        super(request, sc, PLUGIN_NAME);
    }

    /** The same map, read the same way, as the engine's GET /server/configurationMap. */
    @Override
    public Map<String, ConfigurationProperty> getConfigurationMap() {
        try {
            return ConfigurationController.getInstance().getConfigurationProperties();
        } catch (ControllerException e) {
            throw new MirthApiException(e);
        }
    }

    @Override
    public String findUsages(Set<String> keys) {
        return search(keys, false);
    }

    @Override
    public String checkEntries(Set<String> keys) {
        return search(keys, true);
    }

    @Override
    public String getHistory() {
        try {
            return tracker().read();
        } catch (MirthApiException e) {
            throw e;
        } catch (Exception e) {
            throw new MirthApiException(e);
        }
    }

    @Override
    public void setHistoryDays(int days) {
        if (days < ConfigMapHistory.NO_LIMIT || days > ConfigMapHistory.MAX_DAYS) {
            throw new MirthApiException(Response.Status.BAD_REQUEST);
        }
        try {
            tracker().setDays(days);
        } catch (MirthApiException e) {
            throw e;
        } catch (Exception e) {
            throw new MirthApiException(e);
        }
    }

    @Override
    public void clearHistory() {
        try {
            tracker().clear();
        } catch (MirthApiException e) {
            throw e;
        } catch (Exception e) {
            throw new MirthApiException(e);
        }
    }

    private static HistoryTracker tracker() {
        HistoryTracker tracker = HistoryTracker.getInstance();
        if (tracker == null) {
            throw new MirthApiException("The change history is not running. The server log says why.");
        }
        return tracker;
    }

    private String search(Set<String> keys, boolean check) {
        UsageFinder finder = new UsageFinder(keys == null ? Collections.emptySet() : keys);
        List<String> notRead = new ArrayList<String>();
        ObjectXMLSerializer serializer = ObjectXMLSerializer.getInstance();
        try {
            List<Channel> channels = ChannelController.getInstance().getChannels(null);
            List<Channel> visible = new ArrayList<Channel>(redactChannels(channels));
            visible.sort(Comparator.comparing(Channel::getName, String.CASE_INSENSITIVE_ORDER));
            for (Channel channel : visible) {
                try {
                    finder.channel(channel.getName(), isEnabled(channel), serializer.serialize(channel));
                } catch (Exception e) {
                    logger.warn("Could not search channel " + channel.getName() + " for configuration map keys", e);
                    notRead.add(channel.getName());
                }
            }

            for (Map.Entry<String, String> script : new TreeMap<String, String>(ScriptController.getInstance().getGlobalScripts()).entrySet()) {
                finder.globalScript(script.getKey(), script.getValue());
            }

            for (CodeTemplateLibrary library : CodeTemplateController.getInstance().getLibraries(null, true)) {
                for (CodeTemplate template : library.getCodeTemplates()) {
                    finder.codeTemplate(library.getName(), template.getName(), template.getCode());
                }
            }

            for (AlertModel alert : AlertController.getInstance().getAlerts()) {
                finder.alert(alert.getName(), alert.isEnabled(), serializer.serialize(alert));
            }

            // The mail settings are the only server settings that can hold ${key}.
            ServerSettings settings = ConfigurationController.getInstance().getServerSettings();
            finder.serverSetting("SMTP host", settings.getSmtpHost());
            finder.serverSetting("SMTP port", settings.getSmtpPort());
            finder.serverSetting("SMTP timeout", settings.getSmtpTimeout());
            finder.serverSetting("SMTP from address", settings.getSmtpFrom());
            finder.serverSetting("SMTP username", settings.getSmtpUsername());
            finder.serverSetting("SMTP password", settings.getSmtpPassword());

            Map<String, Object> result = new LinkedHashMap<String, Object>();
            if (check) {
                finder.check();
                result.put("missing", finder.missing);
                result.put("unused", finder.unused);
            } else {
                finder.finish();
                result.put("usages", finder.usages);
            }
            result.put("unresolved", finder.unresolved);
            result.put("notRead", notRead);
            result.put("hiddenChannels", visible.size() < channels.size());
            return new ObjectMapper().writeValueAsString(result);
        } catch (Exception e) {
            throw new MirthApiException(e);
        }
    }

    private static boolean isEnabled(Channel channel) {
        return channel.getExportData() == null || channel.getExportData().getMetadata() == null || channel.getExportData().getMetadata().isEnabled();
    }
}

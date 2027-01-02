package io.github.matthydehoog.configmapgroups;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import javax.ws.rs.container.ContainerRequestContext;
import javax.ws.rs.container.ContainerRequestFilter;
import javax.ws.rs.container.ContainerResponseContext;
import javax.ws.rs.container.ContainerResponseFilter;
import javax.ws.rs.core.Context;
import javax.ws.rs.ext.Provider;

import com.mirth.connect.client.core.ControllerException;
import com.mirth.connect.model.User;
import com.mirth.connect.server.controllers.ControllerFactory;

/**
 * Tells {@link HistoryTracker} about the engine's API calls that can change the configuration map,
 * with the user who made them. Every other API call passes through untouched.
 */
@Provider
public class HistoryFilter implements ContainerRequestFilter, ContainerResponseFilter {

    private static final String CALL = HistoryFilter.class.getName();
    private static final String MAP_PATH = "server/configurationMap";
    private static final String SERVER_PATH = "server/configuration";

    @Context
    private HttpServletRequest request;

    /** How this call can change the map, or null if it can't. */
    static ConfigMapHistory.Source source(String method, String path) {
        if ("GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method)) {
            return null;
        }
        String clean = path.replaceAll("^/+|/+$", "");
        if (clean.equals(SERVER_PATH)) {
            return ConfigMapHistory.Source.RESTORE;
        }
        // Newer engines also have a call for one entry: server/configurationMap/(key).
        return clean.equals(MAP_PATH) || clean.startsWith(MAP_PATH + "/") ? ConfigMapHistory.Source.SAVE : null;
    }

    @Override
    public void filter(ContainerRequestContext context) {
        HistoryTracker tracker = HistoryTracker.getInstance();
        if (tracker != null && source(context.getMethod(), context.getUriInfo().getPath()) != null) {
            context.setProperty(CALL, tracker.callStarted());
        }
    }

    @Override
    public void filter(ContainerRequestContext context, ContainerResponseContext response) {
        Object call = context.getProperty(CALL);
        HistoryTracker tracker = HistoryTracker.getInstance();
        if (call == null || tracker == null) {
            return;
        }
        if (response.getStatus() == 401 || response.getStatus() == 403) {
            tracker.callRefused(call);
        } else {
            // Also after an error: restoring a server configuration can fail after it changed the map.
            tracker.callEnded(call, user(), source(context.getMethod(), context.getUriInfo().getPath()));
        }
    }

    /** The name of the user who makes this call, the same way the engine finds it. Null if it isn't known. */
    private String user() {
        try {
            HttpSession session = request.getSession(false);
            Object id = session == null || !Boolean.TRUE.equals(session.getAttribute("authorized")) ? null : session.getAttribute("user");
            if (id != null) {
                return name(Integer.valueOf(id.toString()), null, "User " + id);
            }
            String header = request.getHeader("Authorization");
            if (header != null && header.regionMatches(true, 0, "Basic ", 0, 6)) {
                String login = new String(Base64.getDecoder().decode(header.substring(6).trim()), StandardCharsets.UTF_8);
                String name = login.substring(0, Math.max(0, login.indexOf(':')));
                return name.isEmpty() ? null : name(null, name, name);
            }
        } catch (Exception e) {
            // Then the change is stored without a user.
        }
        return null;
    }

    private static String name(Integer id, String name, String unknown) throws ControllerException {
        User user = ControllerFactory.getFactory().createUserController().getUser(id, name);
        return user == null ? unknown : user.getUsername();
    }
}

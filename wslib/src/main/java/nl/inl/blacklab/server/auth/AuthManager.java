package nl.inl.blacklab.server.auth;

import java.util.HashMap;
import java.util.Map;
import java.util.Map.Entry;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import nl.inl.blacklab.plugins.AuthMethodProvider;
import nl.inl.blacklab.plugins.PluginManager;
import nl.inl.blacklab.server.config.BLSConfigAuth;
import nl.inl.blacklab.server.exceptions.ConfigurationException;
import nl.inl.blacklab.server.lib.User;
import nl.inl.blacklab.server.search.UserRequest;

public class AuthManager {

    private static final Logger logger = LogManager.getLogger(AuthManager.class);

    /**
     * The authentication object, giving information about the currently logged-in
     * user (or at least a session id)
     */
    private AuthMethod authObj = null;

    public AuthManager(BLSConfigAuth authentication) throws ConfigurationException {
        Map<String, String> system = authentication.getSystem();
        String authClass = StringUtils.defaultString(system.get("class"));
        Map<String, Object> authParam = new HashMap<>();
        for (Entry<String, String> entry: system.entrySet()) {
            if (!entry.getKey().equals("class"))
                authParam.put(entry.getKey(), entry.getValue());
        }
        try {
            init(authClass, authParam);
        } catch (ConfigurationException e) {
            logger.error(e.getMessage());
        }
    }

    private void init(String authClass, Map<String, Object> authParam) throws ConfigurationException {
        if (!authClass.isEmpty()) {
            AuthMethodProvider authMethodProvider;
            try {
                authMethodProvider = PluginManager.type(AuthMethodProvider.class).get(authClass);
                authObj = authMethodProvider.get(authMethodProvider.descriptor().validate(authParam));
//                if (!authClass.contains(".")) {
//                    // Allows us to abbreviate the built-in auth classes
//                    authClass = "nl.inl.blacklab.server.auth." + authClass;
//                }
//                Class<? extends AuthMethod> cl = (Class<? extends AuthMethod>)Class.forName(authClass);
//                authObj = cl.getConstructor(Map.class).newInstance(authParam);
            } catch (ConfigurationException e) {
                throw e;
            } catch (Exception e) {
                throw new ConfigurationException("Error instantiating auth system: " + authClass, e);
            }
            logger.info("Auth system initialized: {}", authClass);
        } else {
            logger.info("No auth system configured");
        }
    }

    public void persistUser(UserRequest request, User user) {
        if (authObj != null) {
            // i.e. set cookie
            authObj.persistUser(request, user);
        }
    }

    public AuthMethod getAuthObject() {
        return authObj;
    }
}

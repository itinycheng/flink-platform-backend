package com.flink.platform.web.config.auth;

import com.flink.platform.dao.service.SessionService;
import com.flink.platform.dao.service.UserService;
import com.flink.platform.web.config.AuthProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Token-based authenticator. Active when {@code auth.type=local} (default). */
@Component
@ConditionalOnProperty(name = "auth.type", havingValue = "local", matchIfMissing = true)
public class LocalAuthProvider extends SessionAuthProvider {

    @Autowired
    public LocalAuthProvider(UserService userService, SessionService sessionService, AuthProperties props) {
        super(userService, sessionService, props);
    }
}

package hu.tothgergo.expense;

import hu.tothgergo.expense.user.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

/**
 * The REST API under /api requires HTTP Basic authentication (except registration); everything
 * else (the Angular files, actuator health and metrics) is public. Stateless, no session cookie,
 * so CSRF protection is not needed, and any instance can serve any request.
 */
@Configuration
class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, AuthenticationManager authenticationManager) throws Exception {
        http.authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/auth/register").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().permitAll())
                .authenticationManager(authenticationManager)
                // Plain 401 without a WWW-Authenticate header: the browser shows no login popup,
                // the Angular login page handles it.
                .httpBasic(basic -> basic.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable);
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder(); // bcrypt
    }

    @Bean
    UserDetailsService userDetailsService(AppUserRepository users) {
        return username -> users.findByUsername(username)
                .map(user -> User.withUsername(user.getUsername()).password(user.getPasswordHash()).roles("USER").build())
                .orElseThrow(() -> new UsernameNotFoundException(username));
    }

    @Bean
    AuthenticationManager authenticationManager(UserDetailsService users, PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(passwordEncoder);
        return new CachingAuthenticationManager(new ProviderManager(provider), Duration.ofMinutes(5));
    }

    /**
     * With Basic auth every request carries the password, and checking a bcrypt hash takes
     * 50–100 ms of CPU. A successful check is therefore remembered for a few minutes, keyed by a
     * SHA-256 of the credentials, so repeated API calls stay fast. Failed attempts are never cached.
     */
    static final class CachingAuthenticationManager implements AuthenticationManager {

        private record Entry(Authentication authentication, Instant expiresAt) {}

        private final AuthenticationManager delegate;
        private final Duration ttl;
        private final Map<String, Entry> cache = new ConcurrentHashMap<>();

        CachingAuthenticationManager(AuthenticationManager delegate, Duration ttl) {
            this.delegate = delegate;
            this.ttl = ttl;
        }

        @Override
        public Authentication authenticate(Authentication request) {
            if (!(request instanceof UsernamePasswordAuthenticationToken) || request.getCredentials() == null) {
                return delegate.authenticate(request);
            }
            String key = sha256(request.getName() + ":" + request.getCredentials());
            Entry cached = cache.get(key);
            if (cached != null && cached.expiresAt().isAfter(Instant.now())) {
                return cached.authentication();
            }
            Authentication result = delegate.authenticate(request);
            if (cache.size() > 10_000) {
                cache.clear();
            }
            cache.put(key, new Entry(result, Instant.now().plus(ttl)));
            return result;
        }

        private static String sha256(String s) {
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}

package local.yyy.accounts;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class AccountSecurity {
    static final String LOGIN_TIME = "yyy.login.time";
    private static final long ABSOLUTE_MS = Duration.ofHours(8).toMillis();
    private static final Set<String> SAFE = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    private static final Set<String> ORIGINS = Set.of("http://127.0.0.1:5173", "http://127.0.0.1:8080");

    @Bean CookieSerializer cookieSerializer() {
        var cookie = new DefaultCookieSerializer();
        cookie.setCookieName("YYY_SESSION");
        cookie.setCookiePath("/");
        cookie.setSameSite("Lax");
        cookie.setUseSecureCookie(false);
        cookie.setUseHttpOnlyCookie(true);
        return cookie;
    }

    @Bean HttpSessionSecurityContextRepository securityContexts() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean CookieCsrfTokenRepository csrfTokens() {
        var repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieCustomizer(cookie -> cookie.path("/").sameSite("Lax").secure(false));
        return repository;
    }

    @Bean SecurityFilterChain security(HttpSecurity http, HttpSessionSecurityContextRepository contexts,
            CookieCsrfTokenRepository tokens, ObjectMapper mapper) throws Exception {
        // Accept the CSRF header only. The token is not reflected in a response body.
        var csrfHandler = new CsrfTokenRequestAttributeHandler() {
            @Override public String resolveCsrfTokenValue(HttpServletRequest request,
                    org.springframework.security.web.csrf.CsrfToken token) {
                return request.getHeader(token.getHeaderName());
            }
        };
        http.securityContext(c -> c.securityContextRepository(contexts))
            .csrf(c -> c.csrfTokenRepository(tokens).csrfTokenRequestHandler(csrfHandler))
            .logout(AbstractHttpConfigurer::disable)
            .requestCache(AbstractHttpConfigurer::disable)
            .exceptionHandling(e -> e
                .authenticationEntryPoint((req, res, error) -> write(mapper, res, 401, "UNAUTHENTICATED", "请先登录。"))
                .accessDeniedHandler((req, res, error) -> write(mapper, res, 403, "FORBIDDEN", "请求未通过安全验证。")))
            .authorizeHttpRequests(a -> a
                .requestMatchers("/api/health", "/api/auth/csrf", "/api/auth/register", "/api/auth/login", "/api/auth/logout", "/error").permitAll()
                .anyRequest().authenticated())
            .addFilterBefore(new OncePerRequestFilter() {
                @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res,
                        FilterChain chain) throws ServletException, IOException {
                    String origin = req.getHeader("Origin");
                    if ((!SAFE.contains(req.getMethod()) && origin != null && !ORIGINS.contains(origin))
                            || ("OPTIONS".equals(req.getMethod()) && req.getHeader("Access-Control-Request-Method") != null)) {
                        write(mapper, res, 403, "FORBIDDEN", "请求未通过安全验证。");
                        return;
                    }
                    var session = req.getSession(false);
                    if (session != null && session.getAttribute(LOGIN_TIME) instanceof Long start
                            && System.currentTimeMillis() - start >= ABSOLUTE_MS) session.invalidate();
                    chain.doFilter(req, res);
                }
            }, SecurityContextHolderFilter.class);
        return http.build();
    }

    private static void write(ObjectMapper mapper, HttpServletResponse res, int status, String code, String message)
            throws IOException {
        res.setStatus(status);
        res.setHeader("Cache-Control", "no-store");
        res.setContentType("application/json;charset=UTF-8");
        mapper.writeValue(res.getOutputStream(), new AccountsController.ApiError(code, message));
    }
}

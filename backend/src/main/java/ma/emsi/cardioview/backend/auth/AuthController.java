package ma.emsi.cardioview.backend.auth;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/auth")
public class AuthController {
    @GetMapping("/csrf")
    public CsrfView csrf(CsrfToken token) {
        return new CsrfView(token.getHeaderName(), token.getParameterName(), token.getToken());
    }
    @GetMapping("/me")
    public CardioUser.Profile me(@AuthenticationPrincipal CardioUser user) { return user.profile(); }
    public record CsrfView(String headerName, String parameterName, String token) { }
}

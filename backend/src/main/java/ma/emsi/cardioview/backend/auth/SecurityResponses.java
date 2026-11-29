package ma.emsi.cardioview.backend.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import java.io.IOException;

@Component
public class SecurityResponses {
    private final ObjectMapper json;
    public SecurityResponses(ObjectMapper json) { this.json = json; }
    public void write(HttpServletResponse response, int status, Object body) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-store");
        json.writeValue(response.getOutputStream(), body);
    }
    public void error(HttpServletResponse response, int status, String code, String message) throws IOException {
        write(response, status, new Error(code, message));
    }
    public record Error(String code, String message) { }
}

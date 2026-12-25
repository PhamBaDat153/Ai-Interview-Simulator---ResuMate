package resumate.source.Controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Cho máy tìm kiếm biết trang nào nên đọc. Trang riêng tư còn có thẻ noindex (fragments/head.html).
 */
@RestController
public class SeoController {

    private static final List<String> PUBLIC_PAGES = List.of(
            "/", "/interview/live/setup", "/cv-evaluation", "/register", "/login", "/privacy", "/terms");

    private final String siteUrl;

    public SeoController(@Value("${resumate.base-url}") String baseUrl) {
        this.siteUrl = AccountModelAdvice.withoutTrailingSlash(baseUrl);
    }

    @GetMapping(value = "/robots.txt", produces = MediaType.TEXT_PLAIN_VALUE)
    public String robots() {
        return """
                User-agent: *
                Disallow: /admin
                Disallow: /profile
                Disallow: /api/

                Sitemap: %s/sitemap.xml
                """.formatted(siteUrl);
    }

    @GetMapping(value = "/sitemap.xml", produces = MediaType.APPLICATION_XML_VALUE)
    public String sitemap() {
        return PUBLIC_PAGES.stream()
                .map(path -> "  <url><loc>" + siteUrl + path + "</loc></url>\n")
                .collect(Collectors.joining("", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
                        """, "</urlset>\n"));
    }
}

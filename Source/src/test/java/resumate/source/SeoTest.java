package resumate.source;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Những gì máy tìm kiếm đọc: tiêu đề, mô tả, địa chỉ chính thức, sitemap và ảnh trang chủ.
 */
@SpringBootTest
@AutoConfigureMockMvc
class SeoTest {

    @Autowired
    private MockMvc mockMvc;
    @Value("${resumate.base-url}")
    private String siteUrl;

    private String page(String path) throws Exception {
        return mockMvc.perform(get(path)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private static String find(String html, String pattern) {
        Matcher matcher = Pattern.compile(pattern).matcher(html);
        assertThat(matcher.find()).as(pattern).isTrue();
        return matcher.group(1);
    }

    @Test
    void everyPageInTheSitemapIsDescribedOnce() throws Exception {
        List<String> urls = Pattern.compile("<loc>([^<]+)</loc>").matcher(page("/sitemap.xml")).results()
                .map(match -> match.group(1)).toList();
        Set<String> titles = new HashSet<>();
        Set<String> descriptions = new HashSet<>();
        assertThat(urls).contains(siteUrl + "/", siteUrl + "/cv-evaluation");

        for (String url : urls) {
            String html = page(url.substring(siteUrl.length()));
            assertThat(find(html, "rel=\"canonical\" href=\"([^\"]+)\"")).isEqualTo(url);
            assertThat(html).as(url).doesNotContain("noindex").containsOnlyOnce("<head>").containsOnlyOnce("<h1>");
            String title = find(html, "<title>([^<]+)</title>");
            String description = find(html, "name=\"description\" content=\"([^\"]+)\"");
            assertThat(title.length()).as(title).isLessThanOrEqualTo(60);
            assertThat(description.length()).as(description).isBetween(70, 160);
            titles.add(title);
            descriptions.add(description);
        }

        assertThat(titles).hasSameSizeAs(urls);
        assertThat(descriptions).hasSameSizeAs(urls);
    }

    @Test
    void privatePagesStayOutOfSearch() throws Exception {
        assertThat(page("/forgot-password")).contains("noindex").doesNotContain("canonical").containsOnlyOnce("<head>");
        mockMvc.perform(get("/interview/live/unknown/report")).andExpect(content().string(containsString("noindex")));
        mockMvc.perform(get("/robots.txt")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string(containsString("Sitemap: " + siteUrl + "/sitemap.xml")));
    }

    @Test
    void homePageImagesExistAndHaveAltText() throws Exception {
        String html = page("/");
        List<String> images = Pattern.compile("<img[^>]*src=\"(/images/[^\"]+)\"[^>]*alt=\"[^\"]{20,}\"").matcher(html)
                .results().map(match -> match.group(1)).toList();
        assertThat(images).hasSize(6).doesNotHaveDuplicates();

        for (String image : images) {
            mockMvc.perform(get(image)).andExpect(status().isOk()).andExpect(content().contentType("image/webp"));
        }
        mockMvc.perform(get(find(html, "og:image\" content=\"" + siteUrl + "([^\"]+)\""))).andExpect(status().isOk());
    }
}

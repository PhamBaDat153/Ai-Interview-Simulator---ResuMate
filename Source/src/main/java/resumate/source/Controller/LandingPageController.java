package resumate.source.Controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import resumate.source.Service.PersonalDataService;
import resumate.source.Service.ProfileService;

/**
 * Trang chủ, quyền riêng tư và điều khoản sử dụng.
 */
@Controller
public class LandingPageController {

    private final PersonalDataService personalData;
    private final ProfileService profileService;
    private final String contactEmail;

    public LandingPageController(PersonalDataService personalData, ProfileService profileService,
                                 @Value("${resumate.contact-email:}") String contactEmail) {
        this.personalData = personalData;
        this.profileService = profileService;
        this.contactEmail = contactEmail.trim();
    }

    @GetMapping("/")
    public String landingPage() {
        return "landingPage";
    }

    @GetMapping("/privacy")
    public String privacyPage(Model model) {
        model.addAttribute("keep", personalData.retention());
        model.addAttribute("storageEnabled", profileService.isStorageEnabled());
        model.addAttribute("contactEmail", contactEmail);
        return "privacy";
    }

    @GetMapping("/terms")
    public String termsPage(Model model) {
        model.addAttribute("keep", personalData.retention());
        model.addAttribute("contactEmail", contactEmail);
        return "terms";
    }
}

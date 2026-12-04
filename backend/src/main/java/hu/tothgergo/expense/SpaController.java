package hu.tothgergo.expense;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * The Angular app's pages are routed in the browser. When such a page is opened directly (a
 * refresh or a bookmark), the server returns the app itself, which then shows the right page.
 */
@Controller
class SpaController {

    @GetMapping({"/belepes", "/importok", "/tetelek", "/szabalyok", "/osszesito"})
    String app() {
        return "forward:/index.html";
    }
}

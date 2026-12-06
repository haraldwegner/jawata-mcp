package org.springframework.web.servlet.mvc.support;

public interface RedirectAttributes {
    RedirectAttributes addFlashAttribute(String name, Object value);
}

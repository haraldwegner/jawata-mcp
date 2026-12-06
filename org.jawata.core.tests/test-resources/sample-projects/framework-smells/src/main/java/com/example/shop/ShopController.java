package com.example.shop;

import org.springframework.samples.shop.Order;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class ShopController {

    public String submit(Order order, BindingResult result, Model model,
                         RedirectAttributes redirect, @RequestParam int page) {
        return result.hasErrors() ? "form" : "done";
    }

    public String preview(Order order, BindingResult result, Model model) {
        return "preview";
    }

    public String review(Order order, BindingResult result, Model model) {
        return "review";
    }

    public String fill(Model model) {
        model.addAttribute("a", 1);
        model.addAttribute("b", 2);
        model.addAttribute("c", 3);
        model.addAttribute("d", 4);
        return "fill";
    }
}

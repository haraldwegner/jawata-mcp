package com.example.shop;

import org.springframework.samples.shop.Order;

public class PlainShop {

    public String submit(Order order, String a, String b, String c, String d) {
        return a + b + c + d;
    }

    public String first(String a, int b, long c) {
        return a + b + c;
    }

    public String second(String a, int b, long c) {
        return a + b + c;
    }

    public int render(Order order) {
        return order.total() + order.total() + order.total() + order.total();
    }
}

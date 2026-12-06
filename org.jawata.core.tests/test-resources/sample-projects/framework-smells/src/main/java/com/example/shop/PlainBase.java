package com.example.shop;

public class PlainBase {
    private Integer id;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public boolean isNew() {
        return id == null;
    }

    public String describe() {
        return "plain " + id;
    }

    public int weight() {
        return 1;
    }
}

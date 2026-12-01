package com.example.dao;

import java.util.List;

public class ProductService {

    private final ProductDao dao;

    public ProductService(ProductDao dao) {
        this.dao = dao;
    }

    public List<String> info(long id) {
        return dao.getUpdateInfo(id);
    }

    public int total() {
        return dao.countAll();
    }

    public List<String> find(String term) {
        return dao.search(term);
    }
}

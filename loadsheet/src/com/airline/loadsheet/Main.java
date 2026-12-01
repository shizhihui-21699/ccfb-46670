package com.airline.loadsheet;

import com.airline.loadsheet.api.ApiServer;

public final class Main {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        new ApiServer().start(port);
    }
}

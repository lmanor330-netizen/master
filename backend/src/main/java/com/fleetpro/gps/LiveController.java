package com.fleetpro.gps;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Live fleet status for the dashboard and the map. */
@RestController
public class LiveController {

    private final LiveService live;

    public LiveController(LiveService live) {
        this.live = live;
    }

    @GetMapping("/api/live")
    public LiveSnapshot live() {
        return live.snapshot();
    }
}

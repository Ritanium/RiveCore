package dev.rive.api;

import java.util.UUID;

public interface StaffService {
    boolean onDuty(UUID id);
    boolean vanished(UUID id);
    boolean frozen(UUID id);
}

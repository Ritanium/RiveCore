package dev.rive.api;

import java.util.*;
import java.util.concurrent.CompletionStage;

public interface NetworkService {
    record Server(String id,long heartbeat,int online,int capacity,double tps) {}
    CompletionStage<List<Server>> servers();
}

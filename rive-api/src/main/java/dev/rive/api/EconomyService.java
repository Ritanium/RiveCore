package dev.rive.api;

import java.util.*;
import java.util.concurrent.CompletionStage;

public interface EconomyService {
    record Transfer(UUID id,UUID from,UUID to,long amount,String currency,String action,long time) {}
    /** All amounts are integer hundredths. Reuse requestId only for an identical retry. */
    CompletionStage<Transfer> pay(UUID requestId,UUID from,UUID to,long amount,String currency);
    CompletionStage<Long> balance(UUID player,String currency);
    CompletionStage<List<Transfer>> history(UUID player,int offset);
}

package com.example.wallet;

import java.util.Map;
import java.util.Optional;

public interface WalletRepository {
    Account create();
    Optional<Account> find(String id);
    Account save(Account account);
    Map<String, Account> snapshot();
    void restore(Map<String, Account> accounts);
}

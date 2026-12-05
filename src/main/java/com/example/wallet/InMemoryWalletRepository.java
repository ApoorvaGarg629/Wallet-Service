package com.example.wallet;

import org.springframework.stereotype.Repository;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Repository
public class InMemoryWalletRepository implements WalletRepository {
    private final Map<String, Account> accounts = new ConcurrentHashMap<>();

    @Override public Account create() {
        Account account = new Account(UUID.randomUUID().toString(), 0);
        accounts.put(account.id(), account);
        return account;
    }
    @Override public Optional<Account> find(String id) { return Optional.ofNullable(accounts.get(id)); }
    @Override public Account save(Account account) { accounts.put(account.id(), account); return account; }
    @Override public Map<String, Account> snapshot() { return Map.copyOf(accounts); }
    @Override public void restore(Map<String, Account> restored) { accounts.clear(); accounts.putAll(restored); }
}

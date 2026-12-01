package com.example.book_store.bank;

record BankResponse(String code, String bin, String name, String shortName, String logo, String swiftCode,
                    boolean transferSupported, boolean lookupSupported) {
}

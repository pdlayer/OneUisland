package com.pdlayer.dynamicisland.island;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses a card charge out of a bank push or SMS text (Russian, Kazakh, English).
 * Pure Java so it can be unit-tested on the JVM.
 */
final class PayParser {
    private PayParser() {
    }

    static final class Charge {
        String amount;      // "1 250" (digits with narrow spaces, optional decimals)
        String currency;    // "₸", "₽", "$", "€" or the code as written
        String merchant;    // may be null
        String card;        // last four digits, may be null
        String balance;     // "120 000 ₸", may be null
        boolean keyword;    // a purchase / payment word was found

        String amountText() {
            return "\u2212" + amount + "\u202F" + currency;
        }
    }

    private static final String NUM = "(\\d{1,3}(?:[ \\u00A0\\u202F\\u2009]\\d{3})+|\\d+)(?:[.,](\\d{1,2}))?";
    private static final String CUR = "(₸|тг\\.?|тенге|KZT|₽|руб\\.?|RUB|р\\.?(?![А-Яа-яЁё])|\\$|USD|€|EUR)";
    private static final Pattern AMOUNT_AFTER = Pattern.compile(NUM + "\\s?" + CUR, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern AMOUNT_BEFORE = Pattern.compile("(₸|\\$|€|KZT|USD|EUR|RUB)\\s?" + NUM, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern DEBIT = Pattern.compile(
            "покупк|оплат|списан|снятие|расход|purchase|payment|paid|spent|debit|сатып алу|төлем", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern INCOMING = Pattern.compile(
            "пополнени|зачислен|поступлен|перевод от|получен перевод|возврат|refund|credited|received|кэшбэк|cashback|түсті",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern BALANCE_WORD = Pattern.compile("(доступно|баланс|остаток|balance|available|қолжетімді)[:\\s]*",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern CARD = Pattern.compile(
            "(?:\\*|•|·|карт[аеыу]?\\s*[*•·]?|сч[её]т\\s?|card\\s*[*•·]?|\\.\\.)\\s?(\\d{4})(?!\\d)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern MERCHANT_AFTER_WORD = Pattern.compile(
            "(?:\\sв\\s|^в\\s|\\sat\\s|магазин[еа]?\\s|merchant:?\\s|получатель:?\\s)([^\\n,;]{2,40})", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static Charge parse(CharSequence title, CharSequence text) {
        String all = ((title == null ? "" : title) + "\n" + (text == null ? "" : text)).trim();
        if (all.isEmpty()) return null;
        if (INCOMING.matcher(all).find()) return null;
        Charge c = new Charge();
        c.keyword = DEBIT.matcher(all).find();

        int balanceAt = -1;
        Matcher bw = BALANCE_WORD.matcher(all);
        if (bw.find()) balanceAt = bw.end();

        int amountStart = -1, amountEnd = -1;
        Matcher m = AMOUNT_AFTER.matcher(all);
        while (m.find()) {
            if (balanceAt >= 0 && m.start() >= balanceAt - 1 && m.start() <= balanceAt + 2) {
                if (c.balance == null) c.balance = number(m.group(1), m.group(2)) + "\u202F" + symbol(m.group(3));
                continue;
            }
            if (c.amount == null) {
                c.amount = number(m.group(1), m.group(2));
                c.currency = symbol(m.group(3));
                amountStart = m.start();
                amountEnd = m.end();
            }
        }
        if (c.amount == null) {
            Matcher b = AMOUNT_BEFORE.matcher(all);
            while (b.find()) {
                if (balanceAt >= 0 && b.start() >= balanceAt - 1 && b.start() <= balanceAt + 2) continue;
                c.amount = number(b.group(2), b.group(3));
                c.currency = symbol(b.group(1));
                amountStart = b.start();
                amountEnd = b.end();
                break;
            }
        }
        if (c.amount == null) return null;

        Matcher card = CARD.matcher(all);
        if (card.find()) c.card = card.group(1);

        Matcher mw = MERCHANT_AFTER_WORD.matcher(all);
        String merchant = null;
        while (mw.find()) {
            String cand = clean(cutStops(mw.group(1)));
            if (cand != null && !AMOUNT_AFTER.matcher(cand).find()) {
                merchant = cand;
                break;
            }
        }
        if (merchant == null && amountEnd > 0) merchant = clean(cutStops(all.substring(amountEnd)));
        c.merchant = merchant;
        return c;
    }

    private static final String[] STOPS = {"\n", ",", ";", ". ", "Доступно", "доступно", "Баланс", "баланс", "Остаток",
            "остаток", "Balance", "balance", "Available", "available", "карт", "Карт", "card", "Card", " *", " •"};

    private static String cutStops(String rest) {
        int cut = rest.length();
        for (String stop : STOPS) {
            int i = rest.indexOf(stop);
            if (i >= 0 && i < cut) cut = i;
        }
        return rest.substring(0, cut);
    }

    private static String clean(String s) {
        if (s == null) return null;
        s = s.replaceAll("^[\\s:\\-—–.]+", "").replaceAll("[\\s:\\-—–.,;]+$", "").trim();
        if (s.length() < 2 || s.matches("[\\d\\s*•.]+")) return null;
        if (s.length() > 40) s = s.substring(0, 40).trim();
        return s;
    }

    private static String number(String intPart, String frac) {
        String n = intPart.replaceAll("[ \\u00A0\\u2009]", "\u202F");
        if (frac != null && !frac.matches("0+")) n += "," + frac;
        return n;
    }

    static String symbol(String cur) {
        String c = cur.toLowerCase(Locale.ROOT);
        if (c.startsWith("₸") || c.startsWith("тг") || c.startsWith("тенге") || c.equals("kzt")) return "₸";
        if (c.startsWith("₽") || c.startsWith("руб") || c.equals("rub") || c.startsWith("р")) return "₽";
        if (c.equals("$") || c.equals("usd")) return "$";
        if (c.equals("€") || c.equals("eur")) return "€";
        return cur;
    }
}

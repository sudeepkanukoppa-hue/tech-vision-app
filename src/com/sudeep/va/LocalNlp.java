package com.sudeep.va;

import java.util.*;

/**
 * Pure-Java On-Device NLP Summarizer & Keyword Q&A Engine (zero API key, zero internet).
 * Supports Kannada, Hindi, and English text using Unicode-safe word tokenization,
 * frequency-weighted sentence scoring (extractive summarization), and overlap Q&A ranking.
 */
class LocalNlp {
    private static final Set<String> STOP = new HashSet<String>(Arrays.asList(
            "the","is","are","was","were","am","be","been","being","a","an","and","or","but","if","in","on","at","to",
            "for","of","with","as","by","from","that","this","these","those","it","its","they","them","their","he",
            "him","his","she","her","we","us","our","you","your","not","no","can","will","shall","may","might","do",
            "does","did","has","have","had","about","into","than","then","also","very","just","so","only","more",
            "ಮತ್ತು","ಅಥವಾ","ಇದು","ಅದು","ಆಗಿದೆ","ಎಂದು","ಒಂದು","ಇಲ್ಲ","ಇದೆ","ಈ","ಆ","ಅವರು","ನಾವು","ನೀವು",
            "और","या","यह","वह","है","हैं","था","थे","में","के","की","का","को","से","पर","ने","एक","नहीं","भी","तो"
    ));

    static List<String> sentences(String text) {
        List<String> out = new ArrayList<String>();
        if (text == null) return out;
        String clean = text.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (clean.length() == 0) return out;
        String[] parts = clean.split("(?<=[.!?।\\n])\\s+");
        for (String p : parts) {
            String s = p.trim();
            if (s.length() >= 8) out.add(s);
        }
        if (out.isEmpty()) out.add(clean);
        return out;
    }

    static List<String> tokens(String s) {
        List<String> out = new ArrayList<String>();
        if (s == null) return out;
        StringBuilder w = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isLetterOrDigit(ch) || (ch >= 0x0900 && ch <= 0x0DFF)) {
                w.append(Character.toLowerCase(ch));
            } else if (w.length() > 0) {
                String tok = w.toString();
                if (tok.length() >= 2 && !STOP.contains(tok)) out.add(tok);
                w.setLength(0);
            }
        }
        if (w.length() > 0) {
            String tok = w.toString();
            if (tok.length() >= 2 && !STOP.contains(tok)) out.add(tok);
        }
        return out;
    }

    /** Returns an extractive summary of up to maxSentences highest-scoring sentences in original order. */
    static String summarize(String text, int maxSentences) {
        List<String> sents = sentences(text);
        if (sents.size() <= maxSentences) return text == null ? "" : text.trim();

        Map<String, Integer> freq = new HashMap<String, Integer>();
        for (String s : sents) {
            for (String tok : tokens(s)) {
                Integer cur = freq.get(tok);
                freq.put(tok, cur == null ? 1 : cur + 1);
            }
        }

        final double[] scores = new double[sents.size()];
        for (int i = 0; i < sents.size(); i++) {
            List<String> toks = tokens(sents.get(i));
            if (toks.isEmpty()) continue;
            double sum = 0;
            for (String tok : toks) sum += freq.containsKey(tok) ? freq.get(tok) : 0;
            scores[i] = sum / Math.sqrt(toks.size());
            if (i == 0) scores[i] *= 1.15; // lead sentence boost
        }

        Integer[] order = new Integer[sents.size()];
        for (int i = 0; i < sents.size(); i++) order[i] = i;
        Arrays.sort(order, new Comparator<Integer>() {
            public int compare(Integer a, Integer b) {
                return Double.compare(scores[b], scores[a]);
            }
        });

        List<Integer> picked = new ArrayList<Integer>();
        for (int i = 0; i < Math.min(maxSentences, order.length); i++) picked.add(order[i]);
        Collections.sort(picked);

        StringBuilder sb = new StringBuilder();
        for (int idx : picked) {
            sb.append("• ").append(sents.get(idx)).append("\n\n");
        }
        return sb.toString().trim();
    }

    /** Answers a user question offline by finding the best-matching sentences via keyword overlap. */
    static String answerQuestion(String docText, String question, boolean isKannada) {
        if (docText == null || docText.trim().length() == 0) {
            return isKannada ? "ಡಾಕ್ಯುಮೆಂಟ್‌ನಲ್ಲಿ ಯಾವುದೇ ಪಠ್ಯ ಇಲ್ಲ." : "The document has no text to search.";
        }
        List<String> qToks = tokens(question);
        List<String> sents = sentences(docText);
        if (qToks.isEmpty()) {
            return summarize(docText, 3);
        }

        final double[] scores = new double[sents.size()];
        double best = 0;
        for (int i = 0; i < sents.size(); i++) {
            String lowSent = sents.get(i).toLowerCase(Locale.US);
            List<String> sToks = tokens(sents.get(i));
            Set<String> sSet = new HashSet<String>(sToks);
            double sc = 0;
            for (String q : qToks) {
                if (sSet.contains(q)) sc += 2.0;
                else if (lowSent.contains(q)) sc += 1.0;
            }
            scores[i] = sc;
            if (sc > best) best = sc;
        }

        if (best <= 0) {
            String prefix = isKannada
                    ? "ನೇರ ಉತ್ತರ ಕಂಡುಬಂದಿಲ್ಲ. ಡಾಕ್ಯುಮೆಂಟ್‌ನ ಪ್ರಮುಖ ಸಾರಾಂಶ ಇಲ್ಲಿದೆ:\n\n"
                    : "No exact keyword match found. Here is the closest summary of the document:\n\n";
            return prefix + summarize(docText, 3);
        }

        Integer[] order = new Integer[sents.size()];
        for (int i = 0; i < sents.size(); i++) order[i] = i;
        Arrays.sort(order, new Comparator<Integer>() {
            public int compare(Integer a, Integer b) {
                return Double.compare(scores[b], scores[a]);
            }
        });

        StringBuilder sb = new StringBuilder();
        sb.append(isKannada ? "ಆಫ್‌ಲೈನ್ ಉತ್ತರ:\n" : "Offline Answer:\n");
        int shown = 0;
        for (int idx : order) {
            if (scores[idx] <= 0 || shown >= 3) break;
            sb.append("• ").append(sents.get(idx)).append("\n\n");
            shown++;
        }
        return sb.toString().trim();
    }
}

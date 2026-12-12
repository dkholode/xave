package dev.xave.reader;

import java.io.File;
import java.lang.ref.SoftReference;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

final class Recall {
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}+#]{2,}");
    private static final Set<String> COMMON = new HashSet<>(Arrays.asList(
        "the a an is be was were for at to in and or of as that this there have by with on why from it we they you their our your can when where what how could about who which into any all has had will would did does than its are some article read about".split(" ")));
    private static final int WINDOW = 2, CONTEXTS = 64, CANDIDATES = 48, NEIGHBORS = 10, SOURCES = 2;
    private static final double SIMILAR = 0.25, SUPPORT = 2, RELATED = 0.5;

    // The index holds text, tokens and a vocabulary. Older articles are scored one at a time with the same model.
    private static final long INDEX_BYTES = Math.min(24L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 12);
    private static volatile SoftReference<Library> index = new SoftReference<>(null);

    static final class Hit {
        final File file;
        final String title, quote, note;
        final int offset;
        final double score;
        final boolean direct;

        Hit(File file, String title, String quote, String note, int offset, double score, boolean direct) {
            this.file = file;
            this.title = title;
            this.quote = quote;
            this.note = note;
            this.offset = offset;
            this.score = score;
            this.direct = direct;
        }

        static int compare(Hit a, Hit b) {
            return a.direct != b.direct ? Boolean.compare(b.direct, a.direct) : Double.compare(b.score, a.score);
        }
    }

    private static List<String> words(String text) {
        List<String> result = new ArrayList<>();
        Matcher words = WORD.matcher(text.toLowerCase(Locale.ROOT));
        while (words.find()) {
            String term = words.group();
            if (COMMON.contains(term)) continue;
            if (term.length() > 5 && term.endsWith("s") && !term.endsWith("ss")) term = term.substring(0, term.length()-1);
            result.add(term);
        }
        return result;
    }

    private static Set<String> terms(String text) {
        return new HashSet<>(words(text));
    }

    static List<Hit> search(File[] files, File exclude, String query, boolean notesOnly) {
        Set<String> wanted = terms(query);
        boolean highlights = notesOnly && query.isEmpty();
        Library library = highlights ? null : library(files);
        Map<String, Double> related = highlights ? Collections.emptyMap() : library.related(wanted);
        List<Hit> result = new ArrayList<>();
        for (int i = 0; i < files.length; i++) {
            checkCancelled();
            File file = files[i];
            if (file.equals(exclude) || notesOnly && !ReadingNotes.file(file).isFile()) continue;
            Article article = library != null && i < library.articles.size() ? library.articles.get(i) : Article.read(file);
            if (article == null) continue;
            Hit best = null;
            List<JSONObject> notes;
            try { notes = ReadingNotes.read(file); }
            catch (Exception | StackOverflowError unreadable) { notes = Collections.emptyList(); }
            for (JSONObject mark : notes) {
                String quote = mark.optString("quote"), note = mark.optString("note");
                int at = Passages.locate(article.text, quote, mark.optInt("at"));
                if (at < 0) continue;
                Set<String> words = highlights ? Collections.emptySet() : terms(quote + " " + note);
                double score = highlights ? 1 : score(wanted, related, words);
                if (score <= 0) continue;
                Hit hit = new Hit(file, article.title, quote, note, at, score * 1.5, !Collections.disjoint(wanted, words));
                if (notesOnly) result.add(hit);
                else if (best == null || Hit.compare(hit, best) < 0) best = hit;
            }
            if (notesOnly) continue;
            double titleScore = score(wanted, Collections.emptyMap(), terms(article.title)) * 0.4;
            int paragraph = 0;
            for (int at = 0; at < article.text.length();) {
                int end = article.text.indexOf("\n\n", at);
                if (end < 0) end = article.text.length();
                Set<String> words = article.units == null ? terms(article.text.substring(at, end)) : library.terms(article.units[paragraph++]);
                double score = score(wanted, related, words) + titleScore;
                if (score > 0) {
                    boolean direct = titleScore > 0 || !Collections.disjoint(wanted, words);
                    Hit hit = new Hit(file, article.title, article.text.substring(at, end), "", at, score, direct);
                    if (best == null || Hit.compare(hit, best) < 0) best = hit;
                }
                at = end + 2;
            }
            if (best != null) result.add(best);
        }
        Collections.sort(result, Hit::compare);
        return result;
    }

    private static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    private static Library library(File[] files) {
        int end = 0;
        long bytes = 0;
        while (end < files.length && (bytes += files[end].length()) <= INDEX_BYTES) end++;
        Library current = index.get();
        if (current != null && current.matches(files, end)) return current;
        index.clear();
        current = new Library(Arrays.copyOf(files, end));
        index = new SoftReference<>(current);
        return current;
    }

    private static double score(Set<String> query, Map<String, Double> related, Set<String> words) {
        if (query.isEmpty()) return 0;
        int matched = 0;
        double meaning = 0;
        for (String term : words) {
            if (query.contains(term)) matched++;
            else meaning += related.getOrDefault(term, 0.0);
        }
        return (matched + RELATED * meaning) / Math.sqrt(12.0 + words.size());
    }

    private static final class Article {
        final File file;
        final String title, text;
        final BasicFileAttributes attributes;
        int[] units;

        private Article(File file, BasicFileAttributes attributes, JSONObject doc) throws org.json.JSONException {
            this.file = file;
            this.attributes = attributes;
            title = ReaderDocument.summary(doc).optString("title");
            text = Passages.text(doc);
        }

        static Article read(File file) {
            try {
                BasicFileAttributes attributes = Files.readAttributes(file.toPath(), BasicFileAttributes.class);
                JSONObject doc = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                return new Article(file, attributes, doc);
            } catch (Exception | StackOverflowError unreadable) { return null; }
        }
    }

    // Learns which words the library uses interchangeably: two words are related when each appears
    // near the same other words in passages without the other, counted once per article.
    private static final class Library {
        final List<Article> articles = new ArrayList<>();
        final Map<String, Integer> ids = new HashMap<>();
        final List<String> names = new ArrayList<>();
        // A paragraph repeated across articles, like a quoted post, is learned from once.
        final List<int[]> units = new ArrayList<>();
        final List<Integer> owners = new ArrayList<>();
        int[] articleCounts = new int[256], unitCounts = new int[256];

        boolean matches(File[] files, int end) {
            if (end != articles.size()) return false;
            for (int i = 0; i < end; i++) {
                Article article = articles.get(i);
                if (article == null || !files[i].equals(article.file)) return false;
                try {
                    BasicFileAttributes now = Files.readAttributes(files[i].toPath(), BasicFileAttributes.class);
                    // Restoring a file can preserve its date and size. Atomic replacement gives it a new file key.
                    if (now.fileKey() == null || !now.fileKey().equals(article.attributes.fileKey())
                            || now.size() != article.attributes.size() || !now.lastModifiedTime().equals(article.attributes.lastModifiedTime())) return false;
                } catch (java.io.IOException missing) { return false; }
            }
            return true;
        }

        Library(File[] files) {
            Map<IntBuffer, Integer> seen = new HashMap<>();
            for (File file : files) {
                checkCancelled();
                Article article = Article.read(file);
                articles.add(article);
                if (article == null) continue;
                String text = article.text;
                List<Integer> paragraphs = new ArrayList<>();
                Set<Integer> present = new HashSet<>();
                for (int at = 0; at < text.length();) {
                    checkCancelled();
                    int end = text.indexOf("\n\n", at);
                    if (end < 0) end = text.length();
                    int[] words = ids(text.substring(at, end));
                    for (int id : words) present.add(id);
                    Integer unit = seen.get(IntBuffer.wrap(words));
                    if (unit == null) {
                        unit = units.size();
                        seen.put(IntBuffer.wrap(words), unit);
                        units.add(words);
                        owners.add(articles.size() - 1);
                        for (int id : new HashSet<>(toList(words))) unitCounts[id]++;
                    }
                    paragraphs.add(unit);
                    at = end + 2;
                }
                for (int id : present) articleCounts[id]++;
                article.units = toArray(paragraphs);
            }
        }

        private int[] ids(String paragraph) {
            List<String> words = words(paragraph);
            int[] result = new int[words.size()];
            for (int i = 0; i < result.length; i++) {
                Integer id = ids.get(words.get(i));
                if (id == null) {
                    id = names.size();
                    ids.put(words.get(i), id);
                    names.add(words.get(i));
                    if (id == articleCounts.length) {
                        articleCounts = Arrays.copyOf(articleCounts, id * 2);
                        unitCounts = Arrays.copyOf(unitCounts, id * 2);
                    }
                }
                result[i] = id;
            }
            return result;
        }

        Set<String> terms(int unit) {
            Set<String> result = new HashSet<>();
            for (int id : units.get(unit)) result.add(names.get(id));
            return result;
        }

        Map<String, Double> related(Set<String> wanted) {
            Map<String, Double> result = new HashMap<>();
            Set<Integer> query = new HashSet<>();
            for (String term : wanted) if (ids.containsKey(term)) query.add(ids.get(term));
            Map<Integer, Double> library = new HashMap<>();
            for (int c = 0; !query.isEmpty() && c < names.size(); c++)
                if (shareable(c)) library.put(c, articleCounts[c] * Math.log((articles.size() + 1.0) / articleCounts[c]));
            // A whole passage can supply dozens of query terms. Expand the three most distinctive ones,
            // and still score every literal word in the passage.
            List<Integer> expand = new ArrayList<>(query);
            Collections.sort(expand, (a, b) -> Integer.compare(articleCounts[a], articleCounts[b]));
            for (int q : expand.subList(0, Math.min(3, expand.size()))) {
                checkCancelled();
                List<Integer> with = new ArrayList<>(), without = new ArrayList<>();
                for (int u = 0; u < units.size(); u++) (contains(units.get(u), q) ? with : without).add(u);
                Map<Integer, Double> contexts = strongest(row(with, q), CONTEXTS);
                if (contexts.isEmpty()) continue;
                BitSet centers = new BitSet();
                for (int id : contexts.keySet()) centers.set(id);
                Map<Integer, Double> overlap = new HashMap<>();
                IntPredicate candidate = t -> !query.contains(t) && candidate(t);
                for (Map.Entry<Long, Integer> pair : cooccur(without, centers::get, candidate).entrySet()) {
                    int c = (int) (pair.getKey() >>> 32), t = (int) (long) pair.getKey();
                    overlap.merge(t, contexts.get(c) * weight(t, c, pair.getValue()), Double::sum);
                }
                centers.clear();
                for (int id : strongest(overlap, CANDIDATES).keySet()) centers.set(id);
                Map<Integer, Map<Integer, Double>> rows = rows(cooccur(without, centers::get, this::shareable));
                Map<Integer, Double> similar = new HashMap<>();
                for (int t : rows.keySet()) {
                    checkCancelled();
                    List<Integer> apart = new ArrayList<>();
                    for (int u : with) if (!contains(units.get(u), t)) apart.add(u);
                    double similarity = similarity(row(apart, q), rows.get(t), library);
                    if (similarity >= SIMILAR) similar.put(t, similarity);
                }
                for (Map.Entry<Integer, Double> near : strongest(similar, NEIGHBORS).entrySet())
                    result.merge(names.get(near.getKey()), near.getValue(), Math::max);
            }
            return result;
        }

        private Map<Integer, Double> row(List<Integer> visit, int term) {
            return rows(cooccur(visit, t -> t == term, this::shareable)).getOrDefault(term, Collections.emptyMap());
        }

        private Map<Integer, Map<Integer, Double>> rows(Map<Long, Integer> pairs) {
            Map<Integer, Map<Integer, Double>> rows = new HashMap<>();
            for (Map.Entry<Long, Integer> pair : pairs.entrySet()) {
                int t = (int) (pair.getKey() >>> 32), c = (int) (long) pair.getKey();
                rows.computeIfAbsent(t, k -> new HashMap<>()).put(c, weight(t, c, pair.getValue()));
            }
            return rows;
        }

        // A word from a single article is no evidence of what the reader meant.
        private boolean candidate(int term) {
            return articleCounts[term] >= SOURCES && worded(term);
        }

        // Numbers mostly fill templates, like version and date lines, rather than say what a word means.
        private boolean worded(int term) {
            for (char c : names.get(term).toCharArray()) if (Character.isLetter(c)) return true;
            return false;
        }

        // Each word is learned from paragraphs without the other, so a context found in one paragraph links nothing.
        private boolean shareable(int context) {
            return unitCounts[context] > 1 && worded(context);
        }

        // Pairs of words within WINDOW of each other in the given paragraphs, keyed center << 32 | partner,
        // with the number of articles the pair appears in.
        private Map<Long, Integer> cooccur(List<Integer> visit, IntPredicate centers, IntPredicate partners) {
            Map<Long, Integer> counts = new HashMap<>();
            Set<Long> article = new HashSet<>();
            int owner = -1;
            for (int u : visit) {
                checkCancelled();
                if (owners.get(u) != owner) {
                    for (long pair : article) counts.merge(pair, 1, Integer::sum);
                    article.clear();
                    owner = owners.get(u);
                }
                int[] words = units.get(u);
                for (int i = 0; i < words.length; i++) {
                    if (!centers.test(words[i])) continue;
                    for (int j = Math.max(0, i - WINDOW); j <= Math.min(words.length - 1, i + WINDOW); j++)
                        if (words[j] != words[i] && partners.test(words[j])) article.add((long) words[i] << 32 | words[j]);
                }
            }
            for (long pair : article) counts.merge(pair, 1, Integer::sum);
            return counts;
        }

        // The share of a's articles where b is near it, scaled down as b appears in more of the library:
        // a word found in nearly every article says little about the word beside it.
        private double weight(int a, int b, int articles) {
            return (double) articles / articleCounts[a] * Math.log((this.articles.size() + 1.0) / articleCounts[b]);
        }

        // Cosine of two context rows after removing what every word's row shares with the library as a whole,
        // so a word found everywhere does not look like everything. Discounted when it rests on few shared words.
        private static double similarity(Map<Integer, Double> a, Map<Integer, Double> b, Map<Integer, Double> library) {
            int shared = 0;
            for (int context : a.keySet()) if (b.containsKey(context)) shared++;
            double both = cosine(a, b), left = cosine(a, library), right = cosine(b, library);
            double rest = Math.sqrt((1 - left * left) * (1 - right * right));
            return shared == 0 || rest < 1e-9 ? 0 : (both - left * right) / rest * shared / (shared + SUPPORT);
        }

        private static double cosine(Map<Integer, Double> a, Map<Integer, Double> b) {
            double dot = 0, left = 0, right = 0;
            for (Map.Entry<Integer, Double> context : a.entrySet()) {
                left += context.getValue() * context.getValue();
                Double other = b.get(context.getKey());
                if (other != null) dot += context.getValue() * other;
            }
            for (double weight : b.values()) right += weight * weight;
            return dot / Math.sqrt(left * right);
        }

        private static Map<Integer, Double> strongest(Map<Integer, Double> scores, int limit) {
            List<Map.Entry<Integer, Double>> ranked = new ArrayList<>(scores.entrySet());
            Collections.sort(ranked, (a, b) -> Double.compare(b.getValue(), a.getValue()));
            Map<Integer, Double> result = new HashMap<>();
            for (Map.Entry<Integer, Double> entry : ranked.subList(0, Math.min(limit, ranked.size())))
                if (entry.getValue() > 0) result.put(entry.getKey(), entry.getValue());
            return result;
        }

        private static boolean contains(int[] words, int id) {
            for (int word : words) if (word == id) return true;
            return false;
        }

        private static List<Integer> toList(int[] values) {
            List<Integer> result = new ArrayList<>();
            for (int value : values) result.add(value);
            return result;
        }

        private static int[] toArray(List<Integer> values) {
            int[] result = new int[values.size()];
            for (int i = 0; i < result.length; i++) result[i] = values.get(i);
            return result;
        }
    }
}

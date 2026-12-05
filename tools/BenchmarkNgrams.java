import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.Random;

/**
 * Замер времени запроса подсказок на настольной JVM: тот же путь поиска,
 * что и в SuggestionEngine.predict для следующего слова.
 *
 * Открывает dict_ru.bin и ngrams_ru.bin через mmap и повторяет их логику:
 * точный поиск слов контекста по блокам словаря, бинарный поиск
 * квадрирграммы/триграммы/биграммы, чтение продолжений и слов словаря.
 * Никакого кеша распакованных данных: файлы читаются так же, как в
 * приложении.
 *
 * Запуск: java BenchmarkNgrams.java (файлы берутся из app/src/main/assets).
 */
public class BenchmarkNgrams {

    // --- Словарь: бинарный поиск по блокам, как WordDictionary ----------

    static final class Dict {
        final ByteBuffer data;
        final int entryCount;
        final int blockSize;
        final int blockCount;
        final int blockIndexOffset;
        final int profanityOffset;
        final int profanityCount;
        final byte[][] blockWords = new byte[64][];
        final int[] blockFrequencies = new int[64];
        int decodedBlock = -1;

        Dict(String path) throws Exception {
            RandomAccessFile file = new RandomAccessFile(path, "r");
            FileChannel channel = file.getChannel();
            data = channel.map(FileChannel.MapMode.READ_ONLY, 0L, channel.size());
            data.order(ByteOrder.LITTLE_ENDIAN);
            entryCount = data.getInt(12);
            blockSize = data.getInt(16);
            blockCount = data.getInt(20);
            blockIndexOffset = data.getInt(24);
            profanityOffset = data.getInt(32);
            profanityCount = data.getInt(36);
            if (data.getInt(0) != 0x44574B45) throw new IllegalStateException("EKWD");
        }

        String wordAt(int index) {
            int block = index / blockSize;
            if (block != decodedBlock) decodeBlock(block);
            return new String(blockWords[index - block * blockSize], java.nio.charset.StandardCharsets.UTF_8);
        }

        int frequencyAt(int index) {
            int block = index / blockSize;
            if (block != decodedBlock) decodeBlock(block);
            return blockFrequencies[index - block * blockSize];
        }

        boolean isProfane(int index) {
            int low = 0, high = profanityCount - 1;
            while (low <= high) {
                int middle = (low + high) >>> 1;
                int value = data.getInt(profanityOffset + middle * 4);
                if (value == index) return true;
                if (value < index) low = middle + 1; else high = middle - 1;
            }
            return false;
        }

        int exactIndex(String word) {
            int low = 0, high = blockCount - 1, found = -1;
            while (low <= high) {
                int middle = (low + high) >>> 1;
                if (firstWordOf(middle).compareTo(word) <= 0) {
                    found = middle;
                    low = middle + 1;
                } else {
                    high = middle - 1;
                }
            }
            if (found < 0) return -1;
            int count = decodeBlock(found);
            for (int position = 0; position < count; position++) {
                String candidate = new String(blockWords[position], java.nio.charset.StandardCharsets.UTF_8);
                if (candidate.equals(word)) return found * blockSize + position;
                if (candidate.compareTo(word) > 0) break;
            }
            return -1;
        }

        private String firstWordOf(int block) {
            int position = data.getInt(blockIndexOffset + block * 4);
            int length = data.get(position + 1) & 0xFF;
            byte[] bytes = new byte[length];
            for (int index = 0; index < length; index++) {
                bytes[index] = data.get(position + 2 + index);
            }
            return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        }

        private int decodeBlock(int block) {
            int position = data.getInt(blockIndexOffset + block * 4);
            int count = data.get(position) & 0xFF;
            position++;
            int firstLength = data.get(position) & 0xFF;
            position++;
            byte[] word = new byte[firstLength];
            for (int index = 0; index < firstLength; index++) {
                word[index] = data.get(position + index);
            }
            position += firstLength;
            int frequency = 0, shift = 0;
            while (true) {
                int b = data.get(position++) & 0xFF;
                frequency |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) break;
                shift += 7;
            }
            blockWords[0] = word;
            blockFrequencies[0] = frequency;
            for (int index = 1; index < count; index++) {
                int shared = data.get(position++) & 0xFF;
                int suffixLength = data.get(position++) & 0xFF;
                byte[] suffix = new byte[suffixLength];
                for (int offset = 0; offset < suffixLength; offset++) {
                    suffix[offset] = data.get(position + offset);
                }
                position += suffixLength;
                frequency = 0;
                shift = 0;
                while (true) {
                    int b = data.get(position++) & 0xFF;
                    frequency |= (b & 0x7F) << shift;
                    if ((b & 0x80) == 0) break;
                    shift += 7;
                }
                byte[] merged = new byte[shared + suffixLength];
                System.arraycopy(word, 0, merged, 0, shared);
                System.arraycopy(suffix, 0, merged, shared, suffixLength);
                word = merged;
                blockWords[index] = word;
                blockFrequencies[index] = frequency;
            }
            decodedBlock = block;
            return count;
        }
    }

    // --- N-граммы: бинарный поиск продолжений, как NgramStore ----------

    static final class Ngrams {
        static final int CANDIDATE_LIMIT = 12;
        final ByteBuffer data;
        final int bigramCount;
        final int trigramCount;
        final int quadgramCount;
        final int bigramOffset;
        final int trigramOffset;
        final int quadgramOffset;

        Ngrams(String path) throws Exception {
            RandomAccessFile file = new RandomAccessFile(path, "r");
            FileChannel channel = file.getChannel();
            data = channel.map(FileChannel.MapMode.READ_ONLY, 0L, channel.size());
            data.order(ByteOrder.LITTLE_ENDIAN);
            if (data.getInt(0) != 0x474E4B45) throw new IllegalStateException("EKNG");
            if (data.getInt(4) != 2) throw new IllegalStateException("версия");
            bigramCount = data.getInt(16);
            trigramCount = data.getInt(20);
            quadgramCount = data.getInt(24);
            bigramOffset = data.getInt(28);
            trigramOffset = data.getInt(32);
            quadgramOffset = data.getInt(36);
        }

        int[] quadrigramsAfter(int first, int second, int third) {
            int low = 0, high = quadgramCount;
            while (low < high) {
                int middle = (low + high) >>> 1;
                int base = quadgramOffset + middle * 20;
                int a = data.getInt(base), b = data.getInt(base + 4);
                boolean before = a < first || (a == first && b < second)
                        || (a == first && b == second && data.getInt(base + 8) < third);
                if (before) low = middle + 1; else high = middle;
            }
            int[] result = new int[CANDIDATE_LIMIT * 2];
            int size = 0;
            while (low < quadgramCount && size < CANDIDATE_LIMIT * 2) {
                int base = quadgramOffset + low * 20;
                if (data.getInt(base) != first) break;
                if (data.getInt(base + 4) != second) break;
                if (data.getInt(base + 8) != third) break;
                result[size++] = data.getInt(base + 12);
                result[size++] = data.getInt(base + 16);
                low++;
            }
            return java.util.Arrays.copyOf(result, size);
        }

        int[] trigramsAfter(int first, int second) {
            int low = 0, high = trigramCount;
            while (low < high) {
                int middle = (low + high) >>> 1;
                int base = trigramOffset + middle * 16;
                int a = data.getInt(base);
                boolean before = a < first || (a == first && data.getInt(base + 4) < second);
                if (before) low = middle + 1; else high = middle;
            }
            int[] result = new int[CANDIDATE_LIMIT * 2];
            int size = 0;
            while (low < trigramCount && size < CANDIDATE_LIMIT * 2) {
                int base = trigramOffset + low * 16;
                if (data.getInt(base) != first) break;
                if (data.getInt(base + 4) != second) break;
                result[size++] = data.getInt(base + 8);
                result[size++] = data.getInt(base + 12);
                low++;
            }
            return java.util.Arrays.copyOf(result, size);
        }
    }

    /** Один запрос подсказок: три поиска слова, лестница n-грамм, чтение слов. */
    static int predictNext(Dict dict, Ngrams ngrams, String w1, String w2, String w3) {
        int last = dict.exactIndex(w3);
        int previous = dict.exactIndex(w2);
        int beforePrevious = dict.exactIndex(w1);
        int[] pool;
        if (beforePrevious >= 0 && previous >= 0) {
            pool = ngrams.quadrigramsAfter(beforePrevious, previous, last);
            if (pool.length == 0) pool = ngrams.trigramsAfter(previous, last);
        } else {
            pool = ngrams.trigramsAfter(previous, last);
        }
        int shown = 0;
        for (int i = 0; i + 1 < pool.length && shown < 3; i += 2) {
            String word = dict.wordAt(pool[i]);
            if (dict.isProfane(pool[i])) continue;
            if (!word.isEmpty()) shown++;
        }
        return shown;
    }

    public static void main(String[] args) throws Exception {
        String dir = args.length > 0 ? args[0] : "app/src/main/assets";
        Dict dict = new Dict(dir + "/dict_ru.bin");
        Ngrams ngrams = new Ngrams(dir + "/ngrams_ru.bin");
        System.out.println("слов: " + dict.entryCount
                + ", квадрирграмм: " + ngrams.quadgramCount);

        String[][] contexts = {
            {"как", "у", "тебя"}, {"спасибо", "за", "всё"},
            {"я", "не", "могу"}, {"ты", "знаешь", "что"},
            {"мне", "нужно", "с"}, {"это", "было", "в"},
            {"он", "сказал", "что"}, {"мы", "должны", "быть"},
        };
        Random random = new Random(42);
        long total = 0L, max = 0L;
        int iterations = 20_000;
        for (int i = 0; i < iterations; i++) {
            String[] context = contexts[random.nextInt(contexts.length)];
            long started = System.nanoTime();
            predictNext(dict, ngrams, context[0], context[1], context[2]);
            long elapsed = System.nanoTime() - started;
            total += elapsed;
            max = Math.max(max, elapsed);
        }
        System.out.printf("запросов: %d, среднее: %.3f мс, максимум: %.3f мс%n",
                iterations, total / 1e6 / iterations, max / 1e6);
    }
}

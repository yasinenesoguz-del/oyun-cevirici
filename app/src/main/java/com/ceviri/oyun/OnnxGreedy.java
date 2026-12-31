package com.ceviri.oyun;

import ai.onnxruntime.*;
import com.sentencepiece.Model;
import com.sentencepiece.ResultBuilderImpl;
import com.sentencepiece.SentencePieceAlgorithm;
import java.nio.*;
import java.util.*;

public final class OnnxGreedy {
    private OnnxGreedy() {}

    public static long[] encode(Model tokenizer, SentencePieceAlgorithm algorithm,
                                String prepared, int target, int eos) {
        ResultBuilderImpl builder = new ResultBuilderImpl();
        algorithm.segment(prepared, builder, tokenizer);
        List<Integer> tokens = builder.getTokenIds();
        long[] result = new long[tokens.size() + 2];
        result[0] = target;
        for (int i = 0; i < tokens.size(); i++) result[i+1] = tokens.get(i);
        result[result.length-1] = eos;
        return result;
    }

    public static String decode(Model tokenizer, long[] ids, int start, int eos, int pad) {
        List<Integer> tokens = new ArrayList<>();
        for (long id : ids) {
            if (id != start && id != eos && id != pad) tokens.add(Math.toIntExact(id));
        }
        return tokenizer.decodeSmart(tokens);
    }

    private static OnnxTensor tensor(OrtEnvironment env, long[] data, int length) throws OrtException {
        return OnnxTensor.createTensor(env, LongBuffer.wrap(data, 0, length), new long[]{1, length});
    }

    // Require a long periodic suffix AND a disproportionate expansion. Retry
    // through the existing split path instead of accepting a runaway prefix.
    static boolean runaway(long[] tokens, int n, int sourceLength) {
        if (n < 32 || n < 3 * sourceLength) return false;
        for (int period = 1; period <= 6; period++) {
            int span = Math.max(32, period * 8);
            if (n < span) continue;
            int i = n;
            while (i > n - span + period && tokens[i] == tokens[i-period]) i--;
            if (i == n - span + period) return true;
        }
        return false;
    }

    // Only token ids cross the Java/Python boundary. No boxed vocabulary per step.
    public static long[] run(OrtEnvironment env, OrtSession encoder, OrtSession decoder,
                             long[] ids, long start, long end, int limit) throws OrtException {
        long[] mask = new long[ids.length];
        Arrays.fill(mask, 1);
        try (OnnxTensor source = tensor(env, ids, ids.length);
             OnnxTensor attention = tensor(env, mask, mask.length)) {
            Map<String, OnnxTensor> input = new HashMap<>();
            input.put("input_ids", source);
            if (encoder.getInputNames().contains("attention_mask")) input.put("attention_mask", attention);
            try (OrtSession.Result enc = encoder.run(input)) {
                Map<String, OnnxTensor> feed = new HashMap<>();
                Set<String> names = decoder.getInputNames();
                String key = names.contains("decoder_input_ids") ? "decoder_input_ids" : "input_ids";
                feed.put("encoder_hidden_states", (OnnxTensor)enc.get(0));
                if (names.contains("encoder_attention_mask")) feed.put("encoder_attention_mask", attention);
                else if (names.contains("attention_mask")) feed.put("attention_mask", attention);
                boolean compact = decoder.getOutputNames().contains("rgt_next_id");
                long[] output = new long[limit + 1];
                output[0] = start;
                for (int n = 1; n <= limit; n++) {
                    try (OnnxTensor prefix = tensor(env, output, n)) {
                        feed.put(key, prefix);
                        try (OrtSession.Result result = decoder.run(feed)) {
                            OnnxTensor logits = (OnnxTensor)result.get(0);
                            // Bundled Töz returns one id. Imported decoders still supply full logits.
                            if (compact) {
                                long id = logits.getLongBuffer().get(0);
                                if (id == end) return Arrays.copyOf(output, n);
                                output[n] = id;
                                if (runaway(output, n, ids.length)) return new long[0];
                                continue;
                            }
                            long[] shape = logits.getInfo().getShape();
                            int width = Math.toIntExact(shape[shape.length - 1]);
                            FloatBuffer values = logits.getFloatBuffer();
                            int offset = values.limit() - width;
                            int best = -1;
                            float max = Float.NEGATIVE_INFINITY;
                            for (int i = 0; i < width; i++) {
                                float score = values.get(offset + i);
                                if (score > max) { best = i; max = score; }
                            }
                            if (best < 0) throw new IllegalStateException("ONNX geçersiz çıktı");
                            if (best == end) return Arrays.copyOf(output, n);
                            output[n] = best;
                        }
                    }
                }
                // Empty means retry this sentence in smaller pieces. Never return partial tokens.
                return new long[0];
            }
        }
    }
}

package demo;

import java.util.function.IntBinaryOperator;

public enum Op implements IntBinaryOperator {
    ADD("+") {
        @Override
        public int applyAsInt(int a, int b) {
            return a + b;
        }
    },
    NEG {
        @Override
        public int applyAsInt(int a, int b) {
            return -a;
        }
    };

    private final String sign;

    Op() {
        this("");
    }

    Op(String sign) {
        this.sign = sign;
    }

    record Pair(int left, int right) {
        Pair {
            if (left > right) {
                throw new IllegalArgumentException();
            }
        }

        int sum() {
            return left + right;
        }
    }

    static final Runnable HELLO = new Runnable() {
        @Override
        public void run() {
            System.out.println("hello");
        }
    };

    static final IntBinaryOperator MAX = (a, b) -> {
        return a > b ? a : b;
    };

    int twice(int x) {
        Runnable r = new Runnable() {
            @Override
            public void run() {
                for (int k = 0; k < 2; k++) {
                    System.out.println(k);
                }
            }
        };
        r.run();
        return java.util.stream.IntStream.of(x, x).map(v -> {
            return v;
        }).sum();
    }
}

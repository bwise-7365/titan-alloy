package fixtures.slop;

import java.util.AbstractList;
import java.util.Iterator;
import java.util.function.IntUnaryOperator;

/**
 * Fixture for rules 21, 22 and 24: what they must leave alone. The class header and this
 * comment name what is imported ({@link Iterator}); the empty bodies answer by doing
 * nothing or say why they are empty; the private method is handed on by its name; and the
 * output stands in a function whose work is to print.
 */
abstract class StageFourClean extends AbstractList<String> implements Runnable {

    @Override
    public void run() {
    }

    protected void afterRun() {
    }

    void later() {
        // nothing to release: the list holds no resources
    }

    IntUnaryOperator doubler() {
        return this::twice;
    }

    private int twice(int a) {
        return a * 2;
    }

    void dumpSize() {
        System.out.println(size());
    }
}

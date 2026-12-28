package dev.kerbline.planning;

import java.util.Arrays;

/**
 * The cheapest way to give each row a column of its own: the Hungarian method with shortest paths, in the time of
 * rows² · columns.
 */
final class Assignment {

    /** For what must not be. Larger than any sum of true costs, and small enough to be exact in a sum of them. */
    static final double FORBIDDEN = 1e9;

    private Assignment() {}

    /**
     * Finds the columns.
     *
     * @param costs a rectangle. Costs of {@link #FORBIDDEN} or more mean that a pair is not allowed
     * @return for each row its column, or -1 if there is none left that is allowed. First as many rows as possible get
     *     one, then the sum is as small as possible
     */
    static int[] solve(double[][] costs) {
        int rows = costs.length;
        int columns = rows == 0 ? 0 : costs[0].length;
        if (rows > columns) {
            int[] ofColumns = solve(turned(costs, rows, columns));
            int[] result = new int[rows];
            Arrays.fill(result, -1);
            for (int column = 0; column < columns; column++) {
                if (ofColumns[column] >= 0) {
                    result[ofColumns[column]] = column;
                }
            }
            return result;
        }
        // Row 0 and column 0 are helpers, so everything else begins at 1.
        double[] ofRow = new double[rows + 1];
        double[] ofColumn = new double[columns + 1];
        int[] rowOf = new int[columns + 1];
        int[] previous = new int[columns + 1];
        for (int row = 1; row <= rows; row++) {
            rowOf[0] = row;
            int column = 0;
            double[] least = new double[columns + 1];
            boolean[] isDone = new boolean[columns + 1];
            Arrays.fill(least, Double.POSITIVE_INFINITY);
            do {
                isDone[column] = true;
                int current = rowOf[column];
                int next = 0;
                double step = Double.POSITIVE_INFINITY;
                for (int c = 1; c <= columns; c++) {
                    if (!isDone[c]) {
                        double reduced = Math.min(costs[current - 1][c - 1], FORBIDDEN) - ofRow[current] - ofColumn[c];
                        if (reduced < least[c]) {
                            least[c] = reduced;
                            previous[c] = column;
                        }
                        if (least[c] < step) {
                            step = least[c];
                            next = c;
                        }
                    }
                }
                for (int c = 0; c <= columns; c++) {
                    if (isDone[c]) {
                        ofRow[rowOf[c]] += step;
                        ofColumn[c] -= step;
                    } else {
                        least[c] -= step;
                    }
                }
                column = next;
            } while (rowOf[column] != 0);
            while (column != 0) {
                rowOf[column] = rowOf[previous[column]];
                column = previous[column];
            }
        }
        int[] result = new int[rows];
        Arrays.fill(result, -1);
        for (int c = 1; c <= columns; c++) {
            if (rowOf[c] > 0 && costs[rowOf[c] - 1][c - 1] < FORBIDDEN) {
                result[rowOf[c] - 1] = c - 1;
            }
        }
        return result;
    }

    private static double[][] turned(double[][] costs, int rows, int columns) {
        double[][] turned = new double[columns][rows];
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                turned[column][row] = costs[row][column];
            }
        }
        return turned;
    }
}

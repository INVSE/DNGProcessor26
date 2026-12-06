package amirz.dngprocessor.legacy;

import android.graphics.Bitmap;

import java.nio.IntBuffer;

import amirz.dngprocessor.legacy.generic.GLCoreBase;
import amirz.dngprocessor.legacy.generic.GLProgramBase;
import amirz.dngprocessor.legacy.math.BlockDivider;

import static amirz.dngprocessor.legacy.Constants.BLOCK_HEIGHT;
import static android.opengl.GLES20.*;

public class GLCore extends GLCoreBase {
    private final int mOutWidth, mOutHeight;
    private final IntBuffer mBlockBuffer;
    private final IntBuffer mOutBuffer;

    public GLCore(Bitmap out) {
        super(out.getWidth(), BLOCK_HEIGHT);

        mOutWidth = out.getWidth();
        mOutHeight = out.getHeight();

        mBlockBuffer = IntBuffer.allocate(mOutWidth * BLOCK_HEIGHT);
        mOutBuffer = IntBuffer.allocate(mOutWidth * mOutHeight);
    }

    /**
     * Renders the cached intermediate into {@code out}. The bitmap dimensions
     * must match the dimensions this core was created with; the darkroom uses
     * this to reuse one GL pipeline for repeated look previews.
     */
    public void intermediateToOutput(Bitmap out) {
        intermediateToOutput(out, false);
    }

    /**
     * Renders the cached intermediate into {@code out}. With {@code filtered}
     * the caller has already run the horizontal tent pass; this method only
     * runs the vertical pass per block and reads the pixels back.
     */
    public void intermediateToOutput(Bitmap out, boolean filtered) {
        if (out.getWidth() != mOutWidth || out.getHeight() != mOutHeight) {
            throw new IllegalArgumentException("Output bitmap is "
                    + out.getWidth() + "x" + out.getHeight() + ", expected "
                    + mOutWidth + "x" + mOutHeight);
        }

        GLProgram program = (GLProgram) getProgram();

        // The same core now renders the edited look and the v5 reference in a
        // row, so both buffers must start clean on every pass.
        mOutBuffer.clear();

        BlockDivider divider = new BlockDivider(mOutHeight, BLOCK_HEIGHT);
        int[] row = new int[2];
        while (divider.nextBlock(row)) {
            int y = row[0];
            int height = row[1];
            if (filtered) {
                program.filteredOutputBlock(mOutWidth, y, height);
            } else {
                program.intermediateToOutput(mOutWidth, y, height);
            }
            mBlockBuffer.clear();
            glReadPixels(0, 0, mOutWidth, height, GL_RGBA, GL_UNSIGNED_BYTE, mBlockBuffer);
            if (height < BLOCK_HEIGHT) {
                // This can only happen once
                int[] data = new int[mOutWidth * height];
                mBlockBuffer.get(data);
                mOutBuffer.put(data);
            } else {
                mOutBuffer.put(mBlockBuffer);
            }
        }

        mOutBuffer.position(0);
        out.copyPixelsFromBuffer(mOutBuffer);
    }

    @Override
    protected GLProgramBase createProgram() {
        return new GLProgram();
    }
}

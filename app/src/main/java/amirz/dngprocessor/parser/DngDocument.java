package amirz.dngprocessor.parser;

import android.net.Uri;
import android.util.SparseArray;

import java.util.Arrays;

import amirz.dngprocessor.device.DeviceMap;
import amirz.dngprocessor.params.Base;
import amirz.dngprocessor.params.ChannelMix;
import amirz.dngprocessor.params.EditSettings;
import amirz.dngprocessor.params.ProcessParams;
import amirz.dngprocessor.params.Punch;

/**
 * A parsed DNG whose raw samples stay available for repeated rendering.
 *
 * <p>{@link DngParser} produces one document per file. The export path renders
 * it once into a full-size bitmap; the darkroom keeps the document open so the
 * preview can re-run only the output stage while a look is being edited.</p>
 */
public final class DngDocument {
    public final amirz.dngprocessor.legacy.params.SensorParams sensor;
    public final byte[] raw;
    /** Embedded JPEG preview (IFD0), or null when the DNG has none. */
    public final byte[] previewJpeg;
    /** DNG orientation tag (1..8), applied to the preview bitmaps. */
    public final int orientation;
    public final SparseArray<TIFFTag> tags;
    public final ByteReader.ReaderWithExif reader;
    public final DeviceMap.Device device;
    public final int cropWidth;
    public final int cropHeight;
    public final String name;
    public final Uri uri;

    DngDocument(amirz.dngprocessor.legacy.params.SensorParams sensor, byte[] raw,
                byte[] previewJpeg, int orientation,
                SparseArray<TIFFTag> tags, ByteReader.ReaderWithExif reader,
                DeviceMap.Device device, int cropWidth, int cropHeight,
                String name, Uri uri) {
        this.sensor = sensor;
        this.raw = raw;
        this.previewJpeg = previewJpeg;
        this.orientation = orientation;
        this.tags = tags;
        this.reader = reader;
        this.device = device;
        this.cropWidth = cropWidth;
        this.cropHeight = cropHeight;
        this.name = name;
        this.uri = uri;
    }

    /**
     * Builds the v5 process parameters for this device and the supplied look.
     * Device-specific saturation corrections are applied exactly as in export.
     */
    public amirz.dngprocessor.legacy.params.ProcessParams buildProcess(EditSettings settings) {
        ProcessParams tuned = new ProcessParams();
        tuned.saturationMap = Arrays.copyOf(settings.saturationMap, settings.saturationMap.length);
        tuned.satLimit = settings.satLimit;
        tuned.denoiseFactor = settings.denoiseFactor;
        tuned.lce = false;
        tuned.filmProfile = Base.filmProfile(settings.base);
        device.processCorrection(tags, tuned);

        amirz.dngprocessor.legacy.params.ProcessParams legacy =
                new amirz.dngprocessor.legacy.params.ProcessParams();
        legacy.sharpenFactor = Punch.sharpen(settings.punch);
        legacy.histFactor = Punch.histogram(settings.punch);
        legacy.saturationMap = tuned.saturationMap;
        legacy.satLimit = tuned.satLimit;
        legacy.denoiseFactor = tuned.denoiseFactor;
        legacy.nrMode = settings.nrMode;
        legacy.nrKc = settings.nrKc;
        legacy.nrKy = settings.nrKy;
        legacy.shadowSatGain = settings.shadowSatGain;
        legacy.greenBalanceMode = settings.greenBalanceMode;
        legacy.resizeFiltered = settings.resizeFiltered;
        legacy.lce = Punch.lce(settings.punch);
        legacy.filmProfile = tuned.filmProfile;
        int channel = Base.channelMix(settings.base);
        legacy.channelMatrix = ChannelMix.matrixFor(channel);
        legacy.channelMixEnabled = channel != ChannelMix.OFF;
        legacy.wheelHue = Arrays.copyOf(settings.wheelHue, settings.wheelHue.length);
        legacy.wheelSat = Arrays.copyOf(settings.wheelSat, settings.wheelSat.length);
        legacy.wheelLum = Arrays.copyOf(settings.wheelLum, settings.wheelLum.length);
        return legacy;
    }
}

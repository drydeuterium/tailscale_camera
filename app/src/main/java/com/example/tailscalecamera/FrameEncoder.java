package com.example.tailscalecamera;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;

import androidx.camera.core.ImageProxy;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

final class FrameEncoder {
    private FrameEncoder() {
    }

    static byte[] toJpeg(ImageProxy image, int quality, int manualRotationDegrees) {
        Bitmap bitmap = rgbaImageToBitmap(image);
        int rotationDegrees = normalizeRotation(
                image.getImageInfo().getRotationDegrees() + manualRotationDegrees);
        Bitmap output = rotate(bitmap, rotationDegrees);

        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        output.compress(Bitmap.CompressFormat.JPEG, quality, stream);

        if (output != bitmap) {
            output.recycle();
        }
        bitmap.recycle();

        return stream.toByteArray();
    }

    static byte[] rotateJpeg(byte[] jpeg, int quality, int rotationDegrees) {
        int normalizedRotation = normalizeRotation(rotationDegrees);
        if (normalizedRotation == 0) {
            return jpeg;
        }

        Bitmap bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        if (bitmap == null) {
            return jpeg;
        }

        Bitmap output = rotate(bitmap, normalizedRotation);
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        output.compress(Bitmap.CompressFormat.JPEG, quality, stream);

        if (output != bitmap) {
            output.recycle();
        }
        bitmap.recycle();

        return stream.toByteArray();
    }

    private static Bitmap rgbaImageToBitmap(ImageProxy image) {
        int width = image.getWidth();
        int height = image.getHeight();
        ImageProxy.PlaneProxy plane = image.getPlanes()[0];
        ByteBuffer buffer = plane.getBuffer();
        int rowStride = plane.getRowStride();
        int pixelStride = plane.getPixelStride();

        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        ByteBuffer rgbaBuffer = buffer.duplicate();
        int[] pixels = new int[width * height];

        for (int y = 0; y < height; y++) {
            int rowOffset = y * rowStride;
            int pixelOffset = y * width;
            for (int x = 0; x < width; x++) {
                int offset = rowOffset + x * pixelStride;
                int r = rgbaBuffer.get(offset) & 0xFF;
                int g = rgbaBuffer.get(offset + 1) & 0xFF;
                int b = rgbaBuffer.get(offset + 2) & 0xFF;
                int a = rgbaBuffer.get(offset + 3) & 0xFF;
                pixels[pixelOffset + x] = (a << 24) | (r << 16) | (g << 8) | b;
            }
        }

        bitmap.setPixels(pixels, 0, width, 0, 0, width, height);

        return bitmap;
    }

    private static Bitmap rotate(Bitmap bitmap, int rotationDegrees) {
        if (rotationDegrees == 0) {
            return bitmap;
        }

        Matrix matrix = new Matrix();
        matrix.postRotate(rotationDegrees);
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
    }

    private static int normalizeRotation(int degrees) {
        int normalized = degrees % 360;
        return normalized < 0 ? normalized + 360 : normalized;
    }
}

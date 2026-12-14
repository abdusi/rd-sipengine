/*
 * Copyright (C) 2021 Teluu Inc. (http://www.teluu.com)
 *
 * This program is free software; you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation; either version 2 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the Free Software
 * Foundation, Inc., 59 Temple Place, Suite 330, Boston, MA  02111-1307  USA
 */
package org.pjsip;

import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.util.Range;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.SurfaceHolder;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import org.pjsip.PjCameraInfo2;

public class PjCamera2
{
    private final String TAG = "PjCamera2";

    private final Object lock = new Object();
    private CameraDevice camera = null;
    private CameraCaptureSession previewSession = null;

    private volatile boolean isRunning = false;
    private boolean start_with_fps = true;
    private int camIdx;
    private final long userData;
    private final int fps;
    private final int w;
    private final int h;
    private final int fmt;

    private ImageReader imageReader;
    private HandlerThread handlerThread = null;
    private Handler handler;

    /* For debugging purpose only */
    private final SurfaceView surfaceView;

    native void PushFrame2(long userData_,
                           ByteBuffer plane0, int rowStride0, int pixStride0,
                           ByteBuffer plane1, int rowStride1, int pixStride1,
                           ByteBuffer plane2, int rowStride2, int pixStride2);

    ImageReader.OnImageAvailableListener imageAvailListener = new ImageReader.OnImageAvailableListener() {
        @Override
        public void onImageAvailable(ImageReader reader) {
            if (!isRunning)
                return;

            Image image = null;
            try {
                image = reader.acquireLatestImage();
                if (image == null || !isRunning)
                    return;

                /* Get planes buffers. According to the docs, the buffers are always direct buffers */
                Image.Plane[] planes = image.getPlanes();
                if (planes == null || planes.length == 0 || planes[0] == null)
                    return;

                ByteBuffer plane0 = planes[0].getBuffer();
                if (plane0 == null || !plane0.isDirect()) {
                    Log.w(TAG, "Skipping non-direct camera plane0 buffer");
                    return;
                }
                ByteBuffer plane1 = planes.length > 1 && planes[1] != null ? planes[1].getBuffer() : null;
                ByteBuffer plane2 = planes.length > 2 && planes[2] != null ? planes[2].getBuffer() : null;

                PushFrame2( userData,
                            plane0, planes[0].getRowStride(), planes[0].getPixelStride(),
                            plane1, plane1!=null? planes[1].getRowStride():0, plane1!=null? planes[1].getPixelStride():0,
                            plane2, plane2!=null? planes[2].getRowStride():0, plane2!=null? planes[2].getPixelStride():0);
            } catch (IllegalStateException e) {
                Log.w(TAG, "ImageReader closed while acquiring frame", e);
            } finally {
                if (image != null) {
                    image.close();
                }
            }
        }
    };

    private final CameraDevice.StateCallback camStateCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(CameraDevice c) {
            Log.i(TAG, "CameraDevice.StateCallback.onOpened");
            synchronized (lock) {
                if (!isRunning) {
                    c.close();
                    return;
                }
                camera = c;
            }
            StartPreview();
        }
        @Override
        public void onClosed(CameraDevice c) {
            Log.i(TAG, "CameraDevice.StateCallback.onClosed");
        }
        @Override
        public void onDisconnected(CameraDevice c) {
            Log.i(TAG, "CameraDevice.StateCallback.onDisconnected");
            Stop();
        }
        @Override
        public void onError(CameraDevice c, int error) {
            Log.e(TAG, "CameraDevice.StateCallback.onError: " + error);

            boolean was_with_fps;
            synchronized (lock) {
                was_with_fps = start_with_fps;
            }
            Stop();

            /* First retry */
            if ((error == CameraDevice.StateCallback.ERROR_CAMERA_DEVICE ||
                 error == CameraDevice.StateCallback.ERROR_CAMERA_SERVICE) &&
                was_with_fps)
            {
                Log.i(TAG, "Retrying without enforcing frame rate..");
                synchronized (lock) {
                    start_with_fps = false;
                }
                Start();
            }
        }
    };

    private final SurfaceHolder.Callback surfaceHolderCallback = new SurfaceHolder.Callback() {
        @Override
        public void surfaceCreated(SurfaceHolder holder) {
            Log.d(TAG, "SurfaceHolder.Callback.surfaceCreated");
            boolean canPreview;
            synchronized (lock) {
                canPreview = isRunning && camera != null;
            }
            if (canPreview) {
                StartPreview();
            }
        }

        @Override
        public void surfaceChanged(SurfaceHolder holder,
                                   int format, int width, int height)
        {
            Log.d(TAG, "SurfaceHolder.Callback.surfaceChanged");
        }

        @Override
        public void surfaceDestroyed(SurfaceHolder holder)
        {
            Log.d(TAG, "SurfaceHolder.Callback.surfaceDestroyed");
        }
    };

    public PjCamera2(int idx, int w_, int h_, int fmt_, int fps_,
                    long userData_, SurfaceView surface)
    {
        camIdx = idx;
        w = w_;
        h = h_;
        fmt = fmt_;
        userData = userData_;
        fps = fps_;
        surfaceView = surface;
    }

    public int SwitchDevice(int idx)
    {
        boolean isCaptureRunning = isRunning;
        int oldIdx = camIdx;

        if (isCaptureRunning)
            Stop();

        synchronized (lock) {
            camIdx = idx;
        }

        if (isCaptureRunning) {
            int ret = Start();
            if (ret != 0) {
                /* Try to revert back */
                synchronized (lock) {
                    camIdx = oldIdx;
                }
                Start();
                return ret;
            }
        }

        return 0;
    }

    private void StartPreview()
    {
        try {
            final CameraDevice cam;
            final ImageReader reader;
            final Handler targetHandler;
            List<Surface> surfaceList = new ArrayList<>();
            synchronized (lock) {
                if (!isRunning || camera == null || imageReader == null) {
                    return;
                }
                cam = camera;
                reader = imageReader;
                targetHandler = handler;
                surfaceList.add(reader.getSurface());
                if (surfaceView != null)
                    surfaceList.add(surfaceView.getHolder().getSurface());
            }

            cam.createCaptureSession(surfaceList,
                new CameraCaptureSession.StateCallback() {
                    @Override
                    public void onConfigured(CameraCaptureSession session) {
                        Log.d(TAG, "CameraCaptureSession.StateCallback.onConfigured");

                        try {
                            boolean addCallback = false;
                            synchronized (lock) {
                                if (!isRunning || camera != cam || imageReader != reader) {
                                    session.close();
                                    return;
                                }
                                CaptureRequest.Builder previewBuilder = cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                                previewBuilder.addTarget(reader.getSurface());
                                if (surfaceView != null)
                                    previewBuilder.addTarget(surfaceView.getHolder().getSurface());
                                previewBuilder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
                                if (start_with_fps) {
                                    Range<Integer> fpsRange = new Range<>(fps, fps);
                                    previewBuilder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange);
                                }
                                session.setRepeatingRequest(previewBuilder.build(), null, targetHandler);
                                previewSession = session;
                                addCallback = surfaceView != null;
                            }
                            if (addCallback)
                                surfaceView.getHolder().addCallback(surfaceHolderCallback);
                        } catch (Exception e) {
                            Log.d(TAG, "CameraCaptureSession configuration failed", e);
                            Stop();
                        }
                    }
                    @Override
                    public void onConfigureFailed(CameraCaptureSession session) {
                        Log.e(TAG, "CameraCaptureSession.StateCallback.onConfigureFailed");
                        Stop();
                    }
                }, targetHandler);
        } catch (Exception e) {
            Log.d(TAG, "StartPreview failed", e);
            Stop();
        }
    }

    public int Start()
    {
        if (isRunning) {
            Stop();
        }

        final String cameraId;
        final CameraManager cm;
        final Handler openHandler;
        synchronized (lock) {
            PjCameraInfo2 ci = PjCameraInfo2.GetCameraInfo(camIdx);
            if (ci == null) {
                Log.e(TAG, "Invalid device index: " + camIdx);
                return -1;
            }
            cameraId = ci.id;

            cm = PjCameraInfo2.GetCameraManager();
            if (cm == null)
                return -2;

            handlerThread = new HandlerThread("Cam2HandlerThread");
            handlerThread.start();
            handler = new Handler(handlerThread.getLooper());
            openHandler = handler;

            /* Some say to put a larger maxImages to improve FPS */
            imageReader = ImageReader.newInstance(w, h, fmt, 3);
            imageReader.setOnImageAvailableListener(imageAvailListener, handler);
            isRunning = true;
        }

        try {
            cm.openCamera(cameraId, camStateCallback, openHandler);
        } catch (Exception e) {
            Log.d(TAG, "Failed to open camera", e);
            Stop();
            return -10;
        }

        return 0;
    }

    public void Stop()
    {
        final CameraCaptureSession sessionToClose;
        final CameraDevice cameraToClose;
        final HandlerThread threadToStop;
        final ImageReader readerToClose;

        synchronized (lock) {
            if (!isRunning && camera == null && previewSession == null && imageReader == null && handlerThread == null)
                return;

            isRunning = false;
            Log.d(TAG, "Stopping..");

            sessionToClose = previewSession;
            previewSession = null;

            cameraToClose = camera;
            camera = null;

            threadToStop = handlerThread;
            handlerThread = null;
            handler = null;

            readerToClose = imageReader;
            imageReader = null;

            /* Reset setting */
            start_with_fps = true;
        }

        if (surfaceView != null)
            surfaceView.getHolder().removeCallback(surfaceHolderCallback);

        if (sessionToClose != null) {
            try {
                sessionToClose.close();
            } catch (Exception e) {
                Log.w(TAG, "Failed to close previewSession", e);
            }
        }

        if (cameraToClose != null) {
            try {
                cameraToClose.close();
            } catch (Exception e) {
                Log.w(TAG, "Failed to close camera", e);
            }
        }

        if (threadToStop != null) {
            threadToStop.quitSafely();
            try {
                if (threadToStop.getId() != Thread.currentThread().getId()) {
                    Log.d(TAG, "Wait thread..");
                    threadToStop.join();
                    Log.d(TAG, "Wait thread done");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        if (readerToClose != null) {
            try {
                readerToClose.close();
            } catch (Exception e) {
                Log.w(TAG, "Failed to close imageReader", e);
            }
        }

        Log.d(TAG, "Stopped.");
    }

}

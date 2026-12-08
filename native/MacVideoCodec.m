#import <AVFoundation/AVFoundation.h>
#import <CoreGraphics/CoreGraphics.h>
#import <CoreMedia/CoreMedia.h>
#import <CoreVideo/CoreVideo.h>
#import <Foundation/Foundation.h>
#import <VideoToolbox/VideoToolbox.h>
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

typedef struct {
    int isHevc;
    CMVideoFormatDescriptionRef formatDesc;
    VTDecompressionSessionRef session;
    uint8_t *vps;
    size_t vpsLen;
    uint8_t *sps;
    size_t spsLen;
    uint8_t *pps;
    size_t ppsLen;
    uint8_t *argbBuf;
    size_t argbCap;
    int outWidth;
    int outHeight;
    int hasFrame;
} MacVideoCodecCtx;

typedef struct {
    const uint8_t *ptr;
    size_t len;
} NalSlice;

static void videoDecodeCallback(
        void *decompressionOutputRefCon,
        void *sourceFrameRefCon,
        OSStatus status,
        VTDecodeInfoFlags infoFlags,
        CVImageBufferRef imageBuffer,
        CMTime presentationTimeStamp,
        CMTime presentationDuration) {
    (void)sourceFrameRefCon;
    (void)infoFlags;
    (void)presentationTimeStamp;
    (void)presentationDuration;
    MacVideoCodecCtx *ctx = (MacVideoCodecCtx *)decompressionOutputRefCon;
    if(ctx == NULL || status != noErr || imageBuffer == NULL) {
        return;
    }

    if(CVPixelBufferLockBaseAddress(imageBuffer, kCVPixelBufferLock_ReadOnly) != kCVReturnSuccess) {
        return;
    }
    size_t w = CVPixelBufferGetWidth(imageBuffer);
    size_t h = CVPixelBufferGetHeight(imageBuffer);
    size_t bpr = CVPixelBufferGetBytesPerRow(imageBuffer);
    const uint8_t *src = (const uint8_t *)CVPixelBufferGetBaseAddress(imageBuffer);
    if(src != NULL && w > 0 && h > 0) {
        size_t rowBytes = w * 4;
        size_t needed = rowBytes * h;
        if(needed > ctx->argbCap) {
            uint8_t *grown = (uint8_t *)realloc(ctx->argbBuf, needed);
            if(grown != NULL) {
                ctx->argbBuf = grown;
                ctx->argbCap = needed;
            }
        }
        if(ctx->argbBuf != NULL && ctx->argbCap >= needed) {
            if(bpr == rowBytes) {
                memcpy(ctx->argbBuf, src, needed);
            } else {
                for(size_t y = 0; y < h; y++) {
                    memcpy(ctx->argbBuf + y * rowBytes, src + y * bpr, rowBytes);
                }
            }
            ctx->outWidth = (int)w;
            ctx->outHeight = (int)h;
            ctx->hasFrame = 1;
        }
    }
    CVPixelBufferUnlockBaseAddress(imageBuffer, kCVPixelBufferLock_ReadOnly);
}

static size_t findStartCode(const uint8_t *data, size_t len, size_t pos, size_t *scLenOut) {
    for(size_t i = pos; i + 2 < len; i++) {
        if(data[i] == 0 && data[i + 1] == 0) {
            if(i + 3 < len && data[i + 2] == 0 && data[i + 3] == 1) {
                *scLenOut = 4;
                return i;
            }
            if(data[i + 2] == 1) {
                *scLenOut = 3;
                return i;
            }
        }
    }
    *scLenOut = 0;
    return len;
}

static size_t splitAnnexB(const uint8_t *data, size_t len, NalSlice *out, size_t maxNals, int treatRawIfNoStartCode) {
    if(data == NULL || len == 0 || maxNals == 0) {
        return 0;
    }
    size_t count = 0;
    size_t scLen = 0;
    size_t firstSc = findStartCode(data, len, 0, &scLen);
    if(firstSc >= len) {
        if(treatRawIfNoStartCode) {
            out[0].ptr = data;
            out[0].len = len;
            return 1;
        }
        return 0;
    }
    size_t nalStart = firstSc + scLen;
    while(nalStart < len && count < maxNals) {
        size_t nextScLen = 0;
        size_t nextSc = findStartCode(data, len, nalStart, &nextScLen);
        size_t nalEnd = nextSc;
        if(nalEnd > nalStart) {
            out[count].ptr = data + nalStart;
            out[count].len = nalEnd - nalStart;
            count++;
        }
        if(nextSc >= len || nextScLen == 0) {
            break;
        }
        nalStart = nextSc + nextScLen;
    }
    return count;
}

static int replaceParamBuf(uint8_t **dst, size_t *dstLen, const uint8_t *src, size_t srcLen) {
    if(src == NULL || srcLen == 0) {
        return 0;
    }
    if(*dst != NULL && *dstLen == srcLen && memcmp(*dst, src, srcLen) == 0) {
        return 0;
    }
    uint8_t *copy = (uint8_t *)malloc(srcLen);
    if(copy == NULL) {
        return 0;
    }
    memcpy(copy, src, srcLen);
    free(*dst);
    *dst = copy;
    *dstLen = srcLen;
    return 1;
}

static void destroySession(MacVideoCodecCtx *ctx) {
    if(ctx->session != NULL) {
        VTDecompressionSessionWaitForAsynchronousFrames(ctx->session);
        VTDecompressionSessionInvalidate(ctx->session);
        CFRelease(ctx->session);
        ctx->session = NULL;
    }
    if(ctx->formatDesc != NULL) {
        CFRelease(ctx->formatDesc);
        ctx->formatDesc = NULL;
    }
}

static void rebuildSessionIfReady(MacVideoCodecCtx *ctx) {
    if(ctx->sps == NULL || ctx->spsLen == 0 || ctx->pps == NULL || ctx->ppsLen == 0) {
        return;
    }
    if(ctx->isHevc && (ctx->vps == NULL || ctx->vpsLen == 0)) {
        return;
    }

    destroySession(ctx);

    CMVideoFormatDescriptionRef fmt = NULL;
    OSStatus st = noErr;
    if(ctx->isHevc) {
        const uint8_t *ptrs[3] = {ctx->vps, ctx->sps, ctx->pps};
        const size_t sizes[3] = {ctx->vpsLen, ctx->spsLen, ctx->ppsLen};
        st = CMVideoFormatDescriptionCreateFromHEVCParameterSets(
            kCFAllocatorDefault, 3, ptrs, sizes, 4, NULL, &fmt);
    } else {
        const uint8_t *ptrs[2] = {ctx->sps, ctx->pps};
        const size_t sizes[2] = {ctx->spsLen, ctx->ppsLen};
        st = CMVideoFormatDescriptionCreateFromH264ParameterSets(
            kCFAllocatorDefault, 2, ptrs, sizes, 4, &fmt);
    }
    if(st != noErr || fmt == NULL) {
        return;
    }

    int pxFmtVal = kCVPixelFormatType_32BGRA;
    CFNumberRef pxFmtNum = CFNumberCreate(kCFAllocatorDefault, kCFNumberSInt32Type, &pxFmtVal);
    const void *keys[1] = {kCVPixelBufferPixelFormatTypeKey};
    const void *vals[1] = {pxFmtNum};
    CFDictionaryRef dstAttrs = CFDictionaryCreate(
        kCFAllocatorDefault, keys, vals, 1,
        &kCFTypeDictionaryKeyCallBacks, &kCFTypeDictionaryValueCallBacks);
    CFRelease(pxFmtNum);

    VTDecompressionOutputCallbackRecord cbRec;
    cbRec.decompressionOutputCallback = videoDecodeCallback;
    cbRec.decompressionOutputRefCon = ctx;

    VTDecompressionSessionRef sess = NULL;
    st = VTDecompressionSessionCreate(
        kCFAllocatorDefault, fmt, NULL, dstAttrs, &cbRec, &sess);
    CFRelease(dstAttrs);

    if(st != noErr || sess == NULL) {
        CFRelease(fmt);
        return;
    }
    ctx->formatDesc = fmt;
    ctx->session = sess;
}

static void ingestParamSets(MacVideoCodecCtx *ctx, const uint8_t *data, size_t len, int treatRaw) {
    if(ctx == NULL || data == NULL || len == 0) {
        return;
    }
    NalSlice nals[64];
    size_t n = splitAnnexB(data, len, nals, 64, treatRaw);
    int changed = 0;
    for(size_t i = 0; i < n; i++) {
        if(nals[i].len == 0) {
            continue;
        }
        if(ctx->isHevc) {
            int nalType = (nals[i].ptr[0] >> 1) & 0x3F;
            if(nalType == 32) {
                changed |= replaceParamBuf(&ctx->vps, &ctx->vpsLen, nals[i].ptr, nals[i].len);
            } else if(nalType == 33) {
                changed |= replaceParamBuf(&ctx->sps, &ctx->spsLen, nals[i].ptr, nals[i].len);
            } else if(nalType == 34) {
                changed |= replaceParamBuf(&ctx->pps, &ctx->ppsLen, nals[i].ptr, nals[i].len);
            }
        } else {
            int nalType = nals[i].ptr[0] & 0x1F;
            if(nalType == 7) {
                changed |= replaceParamBuf(&ctx->sps, &ctx->spsLen, nals[i].ptr, nals[i].len);
            } else if(nalType == 8) {
                changed |= replaceParamBuf(&ctx->pps, &ctx->ppsLen, nals[i].ptr, nals[i].len);
            }
        }
    }
    if(changed || ctx->session == NULL) {
        rebuildSessionIfReady(ctx);
    }
}

static void ingestJByteArray(JNIEnv *env, MacVideoCodecCtx *ctx, jbyteArray arr) {
    if(arr == NULL) {
        return;
    }
    jsize len = (*env)->GetArrayLength(env, arr);
    if(len <= 0) {
        return;
    }
    jbyte *bytes = (*env)->GetByteArrayElements(env, arr, NULL);
    if(bytes != NULL) {
        ingestParamSets(ctx, (const uint8_t *)bytes, (size_t)len, 1);
        (*env)->ReleaseByteArrayElements(env, arr, bytes, JNI_ABORT);
    }
}

JNIEXPORT jlong JNICALL
Java_mapk_runtime_MacVideoCodec_nativeOpen(JNIEnv *env, jclass cls,
        jstring mimeStr, jint width, jint height, jbyteArray csd0, jbyteArray csd1) {
    (void)cls;
    (void)width;
    (void)height;
    if(mimeStr == NULL) {
        return 0;
    }
    const char *mime = (*env)->GetStringUTFChars(env, mimeStr, NULL);
    if(mime == NULL) {
        return 0;
    }
    int isHevc = (strcmp(mime, "video/hevc") == 0);
    int isAvc = (strcmp(mime, "video/avc") == 0);
    (*env)->ReleaseStringUTFChars(env, mimeStr, mime);
    if(!isHevc && !isAvc) {
        return 0;
    }

    MacVideoCodecCtx *ctx = (MacVideoCodecCtx *)calloc(1, sizeof(MacVideoCodecCtx));
    if(ctx == NULL) {
        return 0;
    }
    ctx->isHevc = isHevc;
    ingestJByteArray(env, ctx, csd0);
    ingestJByteArray(env, ctx, csd1);
    return (jlong)(intptr_t)ctx;
}

JNIEXPORT void JNICALL
Java_mapk_runtime_MacVideoCodec_nativeSetConfig(JNIEnv *env, jclass cls, jlong handle, jbyteArray csd) {
    (void)cls;
    MacVideoCodecCtx *ctx = (MacVideoCodecCtx *)(intptr_t)handle;
    if(ctx == NULL) {
        return;
    }
    ingestJByteArray(env, ctx, csd);
}

JNIEXPORT jintArray JNICALL
Java_mapk_runtime_MacVideoCodec_nativeDecode(JNIEnv *env, jclass cls,
        jlong handle, jbyteArray inArr, jint offset, jint size, jlong ptsUs, jintArray outDims) {
    (void)cls;
    MacVideoCodecCtx *ctx = (MacVideoCodecCtx *)(intptr_t)handle;
    if(ctx == NULL || inArr == NULL || size <= 0 || offset < 0) {
        return NULL;
    }
    jsize arrLen = (*env)->GetArrayLength(env, inArr);
    if(offset + size > arrLen) {
        return NULL;
    }
    jbyte *inBytes = (*env)->GetByteArrayElements(env, inArr, NULL);
    if(inBytes == NULL) {
        return NULL;
    }

    const uint8_t *buf = (const uint8_t *)(inBytes + offset);
    NalSlice nals[128];
    size_t n = splitAnnexB(buf, (size_t)size, nals, 128, 1);

    //collect any inline parameter sets and compute packed AVCC/HVCC size
    int paramChanged = 0;
    size_t packedSize = 0;
    for(size_t i = 0; i < n; i++) {
        if(nals[i].len == 0) {
            continue;
        }
        if(ctx->isHevc) {
            int nalType = (nals[i].ptr[0] >> 1) & 0x3F;
            if(nalType == 32) {
                paramChanged |= replaceParamBuf(&ctx->vps, &ctx->vpsLen, nals[i].ptr, nals[i].len);
                continue;
            }
            if(nalType == 33) {
                paramChanged |= replaceParamBuf(&ctx->sps, &ctx->spsLen, nals[i].ptr, nals[i].len);
                continue;
            }
            if(nalType == 34) {
                paramChanged |= replaceParamBuf(&ctx->pps, &ctx->ppsLen, nals[i].ptr, nals[i].len);
                continue;
            }
            if(nalType == 35) {
                continue;
            }
        } else {
            int nalType = nals[i].ptr[0] & 0x1F;
            if(nalType == 7) {
                paramChanged |= replaceParamBuf(&ctx->sps, &ctx->spsLen, nals[i].ptr, nals[i].len);
                continue;
            }
            if(nalType == 8) {
                paramChanged |= replaceParamBuf(&ctx->pps, &ctx->ppsLen, nals[i].ptr, nals[i].len);
                continue;
            }
            if(nalType == 9) {
                continue;
            }
        }
        packedSize += 4 + nals[i].len;
    }

    if(paramChanged || ctx->session == NULL) {
        rebuildSessionIfReady(ctx);
    }

    if(packedSize == 0 || ctx->session == NULL || ctx->formatDesc == NULL) {
        (*env)->ReleaseByteArrayElements(env, inArr, inBytes, JNI_ABORT);
        return NULL;
    }

    uint8_t *packed = (uint8_t *)malloc(packedSize);
    if(packed == NULL) {
        (*env)->ReleaseByteArrayElements(env, inArr, inBytes, JNI_ABORT);
        return NULL;
    }

    size_t writePos = 0;
    for(size_t i = 0; i < n; i++) {
        size_t l = nals[i].len;
        if(l == 0) {
            continue;
        }
        if(ctx->isHevc) {
            int nalType = (nals[i].ptr[0] >> 1) & 0x3F;
            if(nalType == 32 || nalType == 33 || nalType == 34 || nalType == 35) {
                continue;
            }
        } else {
            int nalType = nals[i].ptr[0] & 0x1F;
            if(nalType == 7 || nalType == 8 || nalType == 9) {
                continue;
            }
        }
        packed[writePos] = (uint8_t)((l >> 24) & 0xFF);
        packed[writePos + 1] = (uint8_t)((l >> 16) & 0xFF);
        packed[writePos + 2] = (uint8_t)((l >> 8) & 0xFF);
        packed[writePos + 3] = (uint8_t)(l & 0xFF);
        memcpy(packed + writePos + 4, nals[i].ptr, l);
        writePos += 4 + l;
    }

    (*env)->ReleaseByteArrayElements(env, inArr, inBytes, JNI_ABORT);

    CMBlockBufferRef blockBuf = NULL;
    OSStatus st = CMBlockBufferCreateWithMemoryBlock(
        kCFAllocatorDefault, packed, packedSize, kCFAllocatorNull,
        NULL, 0, packedSize, 0, &blockBuf);
    if(st != noErr || blockBuf == NULL) {
        free(packed);
        return NULL;
    }

    CMSampleTimingInfo timing;
    memset(&timing, 0, sizeof(timing));
    timing.duration = kCMTimeInvalid;
    timing.presentationTimeStamp = CMTimeMake(ptsUs, 1000000);
    timing.decodeTimeStamp = kCMTimeInvalid;

    CMSampleBufferRef sampleBuf = NULL;
    st = CMSampleBufferCreateReady(
        kCFAllocatorDefault, blockBuf, ctx->formatDesc,
        1, 1, &timing, 1, &packedSize, &sampleBuf);
    if(st != noErr || sampleBuf == NULL) {
        CFRelease(blockBuf);
        free(packed);
        return NULL;
    }

    ctx->hasFrame = 0;
    st = VTDecompressionSessionDecodeFrame(ctx->session, sampleBuf, 0, NULL, NULL);
    CFRelease(sampleBuf);
    CFRelease(blockBuf);
    free(packed);

    if(st != noErr || !ctx->hasFrame || ctx->outWidth < 1 || ctx->outHeight < 1) {
        return NULL;
    }

    jsize pixelCount = (jsize)ctx->outWidth * (jsize)ctx->outHeight;
    jintArray outArr = (*env)->NewIntArray(env, pixelCount);
    if(outArr == NULL) {
        return NULL;
    }
    (*env)->SetIntArrayRegion(env, outArr, 0, pixelCount, (const jint *)ctx->argbBuf);
    if(outDims != NULL && (*env)->GetArrayLength(env, outDims) >= 2) {
        jint dims[2] = {ctx->outWidth, ctx->outHeight};
        (*env)->SetIntArrayRegion(env, outDims, 0, 2, dims);
    }
    return outArr;
}

JNIEXPORT void JNICALL
Java_mapk_runtime_MacVideoCodec_nativeReset(JNIEnv *env, jclass cls, jlong handle) {
    (void)env;
    (void)cls;
    MacVideoCodecCtx *ctx = (MacVideoCodecCtx *)(intptr_t)handle;
    if(ctx == NULL) {
        return;
    }
    ctx->hasFrame = 0;
    rebuildSessionIfReady(ctx);
}

JNIEXPORT void JNICALL
Java_mapk_runtime_MacVideoCodec_nativeClose(JNIEnv *env, jclass cls, jlong handle) {
    (void)env;
    (void)cls;
    MacVideoCodecCtx *ctx = (MacVideoCodecCtx *)(intptr_t)handle;
    if(ctx == NULL) {
        return;
    }
    destroySession(ctx);
    free(ctx->vps);
    free(ctx->sps);
    free(ctx->pps);
    free(ctx->argbBuf);
    free(ctx);
}

JNIEXPORT jintArray JNICALL
Java_mapk_runtime_MacVideoCodec_nativeExtractFrame(JNIEnv *env, jclass cls,
        jstring pathStr, jlong timeUs, jintArray outDims) {
    (void)cls;
    if(pathStr == NULL) {
        return NULL;
    }
    const char *cPath = (*env)->GetStringUTFChars(env, pathStr, NULL);
    if(cPath == NULL) {
        return NULL;
    }
    NSString *path = [NSString stringWithUTF8String:cPath];
    (*env)->ReleaseStringUTFChars(env, pathStr, cPath);
    if(path == nil) {
        return NULL;
    }

    jintArray result = NULL;
    @autoreleasepool {
        NSURL *url = [NSURL fileURLWithPath:path];
        AVURLAsset *asset = [AVURLAsset URLAssetWithURL:url options:nil];
        AVAssetImageGenerator *gen = [AVAssetImageGenerator assetImageGeneratorWithAsset:asset];
        gen.appliesPreferredTrackTransform = YES;
        gen.requestedTimeToleranceBefore = kCMTimePositiveInfinity;
        gen.requestedTimeToleranceAfter = kCMTimePositiveInfinity;
        gen.maximumSize = CGSizeMake(1280, 1280);

        CMTime target = timeUs < 0 ? kCMTimeZero : CMTimeMake(timeUs, 1000000);
        NSError *err = nil;
        CGImageRef img = [gen copyCGImageAtTime:target actualTime:NULL error:&err];
        if(img == NULL && timeUs > 0) {
            img = [gen copyCGImageAtTime:kCMTimeZero actualTime:NULL error:&err];
        }
        if(img != NULL) {
            size_t w = CGImageGetWidth(img);
            size_t h = CGImageGetHeight(img);
            if(w > 0 && h > 0) {
                size_t byteCount = w * h * 4;
                uint8_t *buf = (uint8_t *)calloc(1, byteCount);
                if(buf != NULL) {
                    CGColorSpaceRef cs = CGColorSpaceCreateDeviceRGB();
                    CGBitmapInfo bi = (CGBitmapInfo)(kCGImageAlphaPremultipliedFirst | kCGBitmapByteOrder32Little);
                    CGContextRef cg = CGBitmapContextCreate(buf, w, h, 8, w * 4, cs, bi);
                    if(cg != NULL) {
                        CGContextDrawImage(cg, CGRectMake(0, 0, (CGFloat)w, (CGFloat)h), img);
                        jsize count = (jsize)(w * h);
                        result = (*env)->NewIntArray(env, count);
                        if(result != NULL) {
                            (*env)->SetIntArrayRegion(env, result, 0, count, (const jint *)buf);
                            if(outDims != NULL && (*env)->GetArrayLength(env, outDims) >= 2) {
                                jint dims[2] = {(jint)w, (jint)h};
                                (*env)->SetIntArrayRegion(env, outDims, 0, 2, dims);
                            }
                        }
                        CGContextRelease(cg);
                    }
                    CGColorSpaceRelease(cs);
                    free(buf);
                }
            }
            CGImageRelease(img);
        }
    }
    return result;
}

JNIEXPORT jlongArray JNICALL
Java_mapk_runtime_MacVideoCodec_nativeExtractMetadata(JNIEnv *env, jclass cls, jstring pathStr) {
    (void)cls;
    if(pathStr == NULL) {
        return NULL;
    }
    const char *cPath = (*env)->GetStringUTFChars(env, pathStr, NULL);
    if(cPath == NULL) {
        return NULL;
    }
    NSString *path = [NSString stringWithUTF8String:cPath];
    (*env)->ReleaseStringUTFChars(env, pathStr, cPath);
    if(path == nil) {
        return NULL;
    }

    jlong meta[6] = {0, 0, 0, 0, 0, 0};
    @autoreleasepool {
        NSURL *url = [NSURL fileURLWithPath:path];
        AVURLAsset *asset = [AVURLAsset URLAssetWithURL:url options:nil];
        CMTime dur = [asset duration];
        if(CMTIME_IS_NUMERIC(dur)) {
            double sec = CMTimeGetSeconds(dur);
            if(sec > 0) {
                meta[0] = (jlong)(sec * 1000.0);
            }
        }
        NSArray<AVAssetTrack *> *videoTracks = [asset tracksWithMediaType:AVMediaTypeVideo];
        if(videoTracks.count > 0) {
            AVAssetTrack *vt = videoTracks[0];
            meta[4] = 1;
            CGSize sz = vt.naturalSize;
            meta[1] = (jlong)sz.width;
            meta[2] = (jlong)sz.height;
            CGAffineTransform t = vt.preferredTransform;
            int deg = (int)llround(atan2(t.b, t.a) * 180.0 / M_PI);
            deg = ((deg % 360) + 360) % 360;
            meta[3] = deg;
        }
        NSArray<AVAssetTrack *> *audioTracks = [asset tracksWithMediaType:AVMediaTypeAudio];
        if(audioTracks.count > 0) {
            meta[5] = 1;
        }
    }

    jlongArray out = (*env)->NewLongArray(env, 6);
    if(out != NULL) {
        (*env)->SetLongArrayRegion(env, out, 0, 6, meta);
    }
    return out;
}

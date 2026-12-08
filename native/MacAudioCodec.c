#include <AudioToolbox/AudioToolbox.h>
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

typedef struct {
    AudioConverterRef converter;
    UInt32 channels;
    UInt32 sampleRate;
    UInt32 bytesPerFrame;
} MacAudioCodecCtx;

typedef struct {
    const uint8_t *data;
    UInt32 size;
    int consumed;
    UInt32 channels;
    AudioStreamPacketDescription pktDesc;
} CodecFeedState;

static OSStatus codecInputDataProc(
        AudioConverterRef inAudioConverter,
        UInt32 *ioNumberDataPackets,
        AudioBufferList *ioData,
        AudioStreamPacketDescription **outDataPacketDescription,
        void *inUserData) {
    (void)inAudioConverter;
    CodecFeedState *feed = (CodecFeedState *)inUserData;
    if(feed == NULL || feed->consumed || feed->size == 0) {
        *ioNumberDataPackets = 0;
        ioData->mNumberBuffers = 1;
        ioData->mBuffers[0].mData = NULL;
        ioData->mBuffers[0].mDataByteSize = 0;
        if(outDataPacketDescription != NULL) {
            *outDataPacketDescription = NULL;
        }
        return (OSStatus)0x656f6620;
    }

    feed->consumed = 1;
    *ioNumberDataPackets = 1;
    ioData->mNumberBuffers = 1;
    ioData->mBuffers[0].mNumberChannels = feed->channels;
    ioData->mBuffers[0].mDataByteSize = feed->size;
    ioData->mBuffers[0].mData = (void *)feed->data;
    if(outDataPacketDescription != NULL) {
        memset(&feed->pktDesc, 0, sizeof(AudioStreamPacketDescription));
        feed->pktDesc.mStartOffset = 0;
        feed->pktDesc.mVariableFramesInPacket = 0;
        feed->pktDesc.mDataByteSize = feed->size;
        *outDataPacketDescription = &feed->pktDesc;
    }
    return noErr;
}

static AudioFormatID mapMimeToFormatId(const char *mime) {
    if(mime == NULL) {
        return 0;
    }
    if(strcmp(mime, "audio/mp4a-latm") == 0) {
        return kAudioFormatMPEG4AAC;
    }
    if(strcmp(mime, "audio/mpeg") == 0) {
        return kAudioFormatMPEGLayer3;
    }
    if(strcmp(mime, "audio/alac") == 0) {
        return kAudioFormatAppleLossless;
    }
    if(strcmp(mime, "audio/flac") == 0) {
        return kAudioFormatFLAC;
    }
    return 0;
}

static void applyMagicCookie(AudioConverterRef converter, AudioFormatID fmtId,
        const uint8_t *csd, size_t len) {
    if(csd == NULL || len == 0) {
        return;
    }
    if(fmtId == kAudioFormatMPEG4AAC && len < 100 && csd[0] != 0x03) {
        size_t decSpecSize = 2 + len;
        size_t decCfgSize = 13 + decSpecSize;
        size_t esPayloadSize = 3 + (2 + decCfgSize) + 3;
        size_t totalSize = 2 + esPayloadSize;
        uint8_t *esds = (uint8_t *)calloc(1, totalSize);
        if(esds != NULL) {
            size_t p = 0;
            esds[p++] = 0x03;
            esds[p++] = (uint8_t)esPayloadSize;
            p += 3; //ES_ID + flags
            esds[p++] = 0x04;
            esds[p++] = (uint8_t)decCfgSize;
            esds[p++] = 0x40; //MPEG-4 audio
            esds[p++] = 0x15; //audio stream
            p += 11; //bufferSizeDB + maxBitrate + avgBitrate
            esds[p++] = 0x05;
            esds[p++] = (uint8_t)len;
            memcpy(esds + p, csd, len);
            p += len;
            esds[p++] = 0x06;
            esds[p++] = 0x01;
            esds[p++] = 0x02;
            OSStatus st = AudioConverterSetProperty(
                converter, kAudioConverterDecompressionMagicCookie, (UInt32)totalSize, esds);
            free(esds);
            if(st == noErr) {
                return;
            }
        }
    }
    AudioConverterSetProperty(
        converter, kAudioConverterDecompressionMagicCookie, (UInt32)len, csd);
}

JNIEXPORT jlong JNICALL
Java_mapk_runtime_MacAudioCodec_nativeOpen(JNIEnv *env, jclass cls,
        jstring mimeStr, jint sampleRate, jint channels, jbyteArray csd0) {
    (void)cls;
    if(mimeStr == NULL) {
        return 0;
    }
    const char *mime = (*env)->GetStringUTFChars(env, mimeStr, NULL);
    if(mime == NULL) {
        return 0;
    }
    AudioFormatID fmtId = mapMimeToFormatId(mime);
    (*env)->ReleaseStringUTFChars(env, mimeStr, mime);
    if(fmtId == 0) {
        return 0;
    }

    UInt32 sr = sampleRate > 0 ? (UInt32)sampleRate : 44100;
    UInt32 ch = channels > 0 ? (UInt32)channels : 2;

    AudioStreamBasicDescription inDesc;
    memset(&inDesc, 0, sizeof(inDesc));
    inDesc.mSampleRate = (Float64)sr;
    inDesc.mFormatID = fmtId;
    inDesc.mChannelsPerFrame = ch;
    if(fmtId == kAudioFormatMPEG4AAC) {
        inDesc.mFramesPerPacket = 1024;
    } else if(fmtId == kAudioFormatMPEGLayer3) {
        inDesc.mFramesPerPacket = 1152;
    }

    AudioStreamBasicDescription outDesc;
    memset(&outDesc, 0, sizeof(outDesc));
    outDesc.mSampleRate = (Float64)sr;
    outDesc.mFormatID = kAudioFormatLinearPCM;
    outDesc.mFormatFlags = kLinearPCMFormatFlagIsSignedInteger | kLinearPCMFormatFlagIsPacked;
    outDesc.mBitsPerChannel = 16;
    outDesc.mFramesPerPacket = 1;
    outDesc.mChannelsPerFrame = ch;
    outDesc.mBytesPerFrame = ch * 2;
    outDesc.mBytesPerPacket = ch * 2;

    AudioConverterRef converter = NULL;
    OSStatus status = AudioConverterNew(&inDesc, &outDesc, &converter);
    if(status != noErr || converter == NULL) {
        return 0;
    }

    if(csd0 != NULL) {
        jsize csdLen = (*env)->GetArrayLength(env, csd0);
        if(csdLen > 0) {
            jbyte *csdBytes = (*env)->GetByteArrayElements(env, csd0, NULL);
            if(csdBytes != NULL) {
                applyMagicCookie(converter, fmtId, (const uint8_t *)csdBytes, (size_t)csdLen);
                (*env)->ReleaseByteArrayElements(env, csd0, csdBytes, JNI_ABORT);
            }
        }
    }

    MacAudioCodecCtx *ctx = (MacAudioCodecCtx *)calloc(1, sizeof(MacAudioCodecCtx));
    if(ctx == NULL) {
        AudioConverterDispose(converter);
        return 0;
    }
    ctx->converter = converter;
    ctx->channels = ch;
    ctx->sampleRate = sr;
    ctx->bytesPerFrame = outDesc.mBytesPerFrame;
    return (jlong)(uintptr_t)ctx;
}

JNIEXPORT jint JNICALL
Java_mapk_runtime_MacAudioCodec_nativeDecode(JNIEnv *env, jclass cls,
        jlong handle, jbyteArray inArr, jint offset, jint size, jbyteArray outArr) {
    (void)cls;
    if(handle == 0 || inArr == NULL || outArr == NULL || offset < 0 || size < 1) {
        return 0;
    }
    jsize inCap = (*env)->GetArrayLength(env, inArr);
    jsize outCap = (*env)->GetArrayLength(env, outArr);
    if(offset + size > inCap || outCap < 1) {
        return 0;
    }
    MacAudioCodecCtx *ctx = (MacAudioCodecCtx *)(uintptr_t)handle;
    if(ctx->converter == NULL || ctx->bytesPerFrame == 0) {
        return 0;
    }

    uint8_t *inCopy = (uint8_t *)malloc((size_t)size);
    if(inCopy == NULL) {
        return 0;
    }
    (*env)->GetByteArrayRegion(env, inArr, offset, size, (jbyte *)inCopy);

    jbyte *outPtr = (*env)->GetByteArrayElements(env, outArr, NULL);
    if(outPtr == NULL) {
        free(inCopy);
        return 0;
    }

    CodecFeedState feed;
    memset(&feed, 0, sizeof(feed));
    feed.data = inCopy;
    feed.size = (UInt32)size;
    feed.consumed = 0;
    feed.channels = ctx->channels;

    jint totalWritten = 0;
    while(outCap - totalWritten >= (jint)ctx->bytesPerFrame) {
        UInt32 packets = (UInt32)(outCap - totalWritten) / ctx->bytesPerFrame;
        AudioBufferList abl;
        abl.mNumberBuffers = 1;
        abl.mBuffers[0].mNumberChannels = ctx->channels;
        abl.mBuffers[0].mDataByteSize = (UInt32)(outCap - totalWritten);
        abl.mBuffers[0].mData = (uint8_t *)outPtr + totalWritten;

        OSStatus st = AudioConverterFillComplexBuffer(
            ctx->converter, codecInputDataProc, &feed, &packets, &abl, NULL);
        if(packets > 0 && abl.mBuffers[0].mDataByteSize > 0) {
            totalWritten += (jint)abl.mBuffers[0].mDataByteSize;
        }
        if(packets == 0 || st != noErr) {
            break;
        }
    }

    (*env)->ReleaseByteArrayElements(env, outArr, outPtr, totalWritten > 0 ? 0 : JNI_ABORT);
    free(inCopy);
    return totalWritten;
}

JNIEXPORT void JNICALL
Java_mapk_runtime_MacAudioCodec_nativeReset(JNIEnv *env, jclass cls, jlong handle) {
    (void)env;
    (void)cls;
    if(handle == 0) {
        return;
    }
    MacAudioCodecCtx *ctx = (MacAudioCodecCtx *)(uintptr_t)handle;
    if(ctx->converter != NULL) {
        AudioConverterReset(ctx->converter);
    }
}

JNIEXPORT void JNICALL
Java_mapk_runtime_MacAudioCodec_nativeClose(JNIEnv *env, jclass cls, jlong handle) {
    (void)env;
    (void)cls;
    if(handle == 0) {
        return;
    }
    MacAudioCodecCtx *ctx = (MacAudioCodecCtx *)(uintptr_t)handle;
    if(ctx->converter != NULL) {
        AudioConverterDispose(ctx->converter);
        ctx->converter = NULL;
    }
    free(ctx);
}

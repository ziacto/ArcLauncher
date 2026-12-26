// Play Asset Delivery pack for the offline Kokoro voice (~166 MB: model.int8.onnx, voices.bin, lexicons,
// espeak-ng-data). Install-time delivery: Play installs it together with the app, and its files show up in the
// app's normal AssetManager (context.assets), so KokoroVoice loads "kokoro/…" exactly as before. Keeping it out
// of the base module keeps the base download under Play's 200 MB limit.
// APK builds (assembleDebug / assembleRelease, sideloading, tests) don't support asset packs, so app/build.gradle.kts
// adds this folder to the app's own assets for every build that isn't an App Bundle.
plugins {
    id("com.android.asset-pack")
}

assetPack {
    packName.set("kokoro_pack")
    dynamicDelivery {
        deliveryType.set("install-time")
    }
}

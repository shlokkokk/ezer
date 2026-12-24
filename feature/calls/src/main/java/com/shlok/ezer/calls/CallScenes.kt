package com.shlok.ezer.calls

import com.shlok.ezer.core.calls.PhoneCallScene
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.calls

internal object CallScenes {
    private val en = mapOf(
        PhoneCallScene.Restaurant to "party size, date and arrival time, private room or main hall, dietary needs, deposit or minimum spend",
        PhoneCallScene.Salon to "which service, a preferred stylist, arrival time, whether you have been there before",
        PhoneCallScene.Hotel to "booking number or guest name, check-in and check-out dates, room type, fees for changing or cancelling",
        PhoneCallScene.Delivery to "tracking number, delivery address, recipient name and phone, when someone is home, whether a locker or pickup point is fine",
        PhoneCallScene.Clinic to "what the visit is for, first or follow-up visit, which day suits, whether to book right away",
        PhoneCallScene.Cancellation to "account or registered phone number, the reason for cancelling, a retention offer, how a refund is paid",
        PhoneCallScene.Repair to "exact address and unit, what the problem is, when someone can be home, call-out and parts fees",
        PhoneCallScene.CarService to "plate number, car model, mileage, which services, arrival time, whether pick-up and drop-off is needed",
    )

    fun commonAsksEn(scene: PhoneCallScene): String =
        "On this kind of call the other party often asks about: ${en.getValue(scene)}. Have answers ready; never invent details " +
            "that are not in the goal or background, and say you are not sure or will confirm later instead."

    fun label(scene: PhoneCallScene): String = when (scene) {
        PhoneCallScene.Restaurant -> S.calls.callSceneRestaurant
        PhoneCallScene.Salon -> S.calls.callSceneSalon
        PhoneCallScene.Hotel -> S.calls.callSceneHotel
        PhoneCallScene.Delivery -> S.calls.callSceneDelivery
        PhoneCallScene.Clinic -> S.calls.callSceneClinic
        PhoneCallScene.Cancellation -> S.calls.callSceneCancellation
        PhoneCallScene.Repair -> S.calls.callSceneRepair
        PhoneCallScene.CarService -> S.calls.callSceneCarService
    }
}

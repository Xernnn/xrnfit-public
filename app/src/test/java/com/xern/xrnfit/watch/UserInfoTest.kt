package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Commands
import org.junit.Assert.assertEquals
import org.junit.Test

/** 8/0: the owner's profile and goals, as the watch takes them (Gadgetbridge's UserInfo). */
class UserInfoTest {
    // The calories goal was Gadgetbridge's 350 for everyone, whatever xrnfit's own goals said.
    @Test fun the_calories_goal_is_the_one_given() {
        val c = Command(Commands.userInfo(178, 72.5f, 19_900_315, female = false, age = 36, goalSteps = 9_000, goalCalories = 380))
        val info = c.health!!.msg(1)!!
        assertEquals(178L, info.uint(1))
        assertEquals(380L, info.uint(6))
        assertEquals(9_000L, info.uint(7))
        assertEquals(12L, info.uint(9))
        assertEquals(30L, info.uint(11))
    }
}

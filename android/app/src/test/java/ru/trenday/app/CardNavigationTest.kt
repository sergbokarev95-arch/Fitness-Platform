package ru.trenday.app

import org.junit.Assert.assertEquals
import org.junit.Test

class CardNavigationTest {
    @Test fun sectionBackCannotDismissOverviewEvenIfDeliveredTwice(){
        for(section in CardPage.values().filter{it!=CardPage.HOME}){
            assertEquals(CardBack.OVERVIEW,cardBackAction(CardPage.HOME,section,section,false,false,false))
            assertEquals(CardBack.IGNORE,cardBackAction(CardPage.HOME,CardPage.HOME,section,false,false,false))
        }
    }

    @Test fun guardsAndStandalonePaymentRemainIndependent(){
        val page=CardPage.PROFILE
        assertEquals(CardBack.DISCARD,cardBackAction(CardPage.HOME,page,page,false,true,false))
        assertEquals(CardBack.IGNORE,cardBackAction(CardPage.HOME,page,page,true,false,false))
        assertEquals(CardBack.CHECK,cardBackAction(CardPage.HOME,page,page,false,false,true))
        assertEquals(CardBack.DIRECT_EXIT,cardBackAction(CardPage.PAY,CardPage.BALANCE,CardPage.BALANCE,false,false,false))
    }
}

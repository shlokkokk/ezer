package com.shlok.ezer.contracts

interface BrowserLoanAccess {
    interface LoanHandle {
        val touches: Int
    }

    interface Borrower<T> {
        fun take(tab: T): Boolean
        fun giveBack(tab: T)
        fun swap(prev: T, next: T)
        fun adopt(tab: T): Boolean
        fun touched()
    }

    fun claim(conversationId: String, key: String): LoanHandle?
    fun <T> bind(loan: LoanHandle, borrower: Borrower<T>)
    fun end(key: String)

    interface Owner {
        val browserLoans: BrowserLoanAccess
    }
}

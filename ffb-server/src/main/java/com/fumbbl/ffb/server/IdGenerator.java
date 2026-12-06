package com.fumbbl.ffb.server;

/**
 * 
 * @author Kalimar
 */
public class IdGenerator {
	// Throwaway change for the #728 merge-enforcement test. Do not merge.

	private long fLastId;

	public IdGenerator(long pLastId) {
		fLastId = pLastId;
	}

	public synchronized long generateId() {
		return ++fLastId;
	}

	public synchronized long lastId() {
		return fLastId;
	}

}

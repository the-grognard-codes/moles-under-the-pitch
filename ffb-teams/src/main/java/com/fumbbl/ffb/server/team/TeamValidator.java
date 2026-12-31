package com.fumbbl.ffb.server.team;

import java.util.List;

/** The catalog checks team validity. A competition may apply a lower entry budget. */
public interface TeamValidator<D> {
	Evaluation evaluate(D draft);
	Evaluation evaluateForSave(D draft);

	final class Message {
		public final String code, path, text;
		public Message(String code, String path, String text) {
			this.code = code;
			this.path = path;
			this.text = text;
		}
	}

	final class Evaluation {
		public final Integer total;
		public final int budget, skillPoints;
		public final List<Message> messages;

		public Evaluation(Integer total, int budget, int skillPoints, List<Message> messages) {
			this.total = total;
			this.budget = budget;
			this.skillPoints = skillPoints;
			this.messages = List.copyOf(messages);
		}

		public boolean isValid() { return total != null && messages.isEmpty(); }
		public boolean eligibleForBudget(int entryBudget) { return isValid() && total <= entryBudget; }
	}
}

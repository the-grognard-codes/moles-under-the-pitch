package com.fumbbl.ffb.server.match;


import java.io.StringReader;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LobbyBatchReadTest {
	@Test void documentQueriesStayConstantAtOneAndOneHundredEntries() throws Exception {
		for (int count : List.of(1, 100)) {
			Connection connection = mock(Connection.class);
			PreparedStatement query = mock(PreparedStatement.class);
			ResultSet rows = rows(count, "{}");
			when(connection.prepareStatement(anyString())).thenReturn(query);
			when(query.executeQuery()).thenReturn(rows);
			AtomicInteger opens = new AtomicInteger();
			JdbcMatchRepository repository = new JdbcMatchRepository(() -> { opens.incrementAndGet(); return connection; });
			assertEquals(count, repository.findAll(ids(count), new LobbyReadBudget()).size());
			assertEquals(1, opens.get()); verify(query).executeQuery(); verify(connection).close();
		}
	}

	private List<String> ids(int count) {
		List<String> ids = new ArrayList<>(); for (int index = 0; index < count; index++) ids.add("id-" + index); return ids;
	}

	private ResultSet rows(int count, String json) throws Exception {
		ResultSet rows = mock(ResultSet.class); AtomicInteger index = new AtomicInteger(-1);
		when(rows.next()).thenAnswer(call -> index.incrementAndGet() < count);
		when(rows.getString(1)).thenAnswer(call -> "id-" + index.get());
		when(rows.getLong(2)).thenReturn(1L); when(rows.getLong(5)).thenReturn(1L);
		when(rows.getInt(2)).thenReturn(1);
		when(rows.getCharacterStream(3)).thenAnswer(call -> new StringReader(json));
		return rows;
	}
}

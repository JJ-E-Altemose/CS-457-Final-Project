package com.viperthesniperstudios.protocol;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class OtherClientDisconnected extends Message
{
    protected OtherClientDisconnected(MessageHeader header)
    {
        super(header);
    }

    public OtherClientDisconnected()
    {
        super(new MessageHeader(0, TypeID.OTHER_CLIENT_DISCONNECTED));
    }

    @Override
    public Message readFromStream(InputStream inputStream) throws IOException
    {
        return this;
    }

    @Override
    public Message newMessageFromStream(MessageHeader header, InputStream inputStream) throws IOException
    {
        return new OtherClientDisconnected(header).readFromStream(inputStream);
    }

    @Override
    public void writeToStream(OutputStream outputStream) throws IOException
    {
        header.writeToStream(outputStream);
    }
}

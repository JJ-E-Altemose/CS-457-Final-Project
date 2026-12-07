package com.viperthesniperstudios.server;

import com.viperthesniperstudios.minesweeper.GameLoss;
import com.viperthesniperstudios.minesweeper.GameWin;
import com.viperthesniperstudios.protocol.CellByte;
import com.viperthesniperstudios.protocol.FlagCellRequest;
import com.viperthesniperstudios.protocol.FlagCellResponse;
import com.viperthesniperstudios.protocol.GameEnd;
import com.viperthesniperstudios.protocol.GameState;
import com.viperthesniperstudios.protocol.Message;
import com.viperthesniperstudios.protocol.MessageFactory;
import com.viperthesniperstudios.protocol.OtherClientDisconnected;
import com.viperthesniperstudios.protocol.RevealCellRequest;
import com.viperthesniperstudios.protocol.RevealCellResponse;
import com.viperthesniperstudios.protocol.RoundEnd;
import com.viperthesniperstudios.protocol.SelectBoardAck;
import com.viperthesniperstudios.protocol.SelectBoardRequest;
import com.viperthesniperstudios.protocol.SelectBoardResponse;
import com.viperthesniperstudios.protocol.Unacceptable;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Random;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class ClientHandler
{
    private static final int MAX_ROUNDS = 3;
    static final int BOARD_WIDTH = 7;
    static final int BOARD_HEIGHT = 7;
    static final int BOARD_BOMBS = 8;

    public long lastFlaggedCorrectlyTime;
    public long lastRevealedTime;
    public long roundStartTime;
    public long totalRoundTime = 0;
    public long lastRoundTime = 0;
    public int flaggedBombCount;
    public int roundsComplete = 0;
    public boolean isAlive = true;

    private Socket socket;
    private InputStream inputStream;
    private OutputStream outputStream;
    private Minesweeper minesweeper;

    private Random random;

    ClientHandler otherClient;
    private CyclicBarrier barrier;

    public ClientHandler(CyclicBarrier barrier, Random random) throws IOException
    {
        this.barrier = barrier;
        this.random = random;
        this.minesweeper = new Minesweeper(BOARD_WIDTH,BOARD_HEIGHT,BOARD_BOMBS,random.nextLong());
    }

    public boolean otherDissconnected = false;

    public void handle(Socket socket, ClientHandler otherClient, ServerSocket reconnect) throws IOException, InterruptedException, BrokenBarrierException
    {
        this.socket = socket;
        this.inputStream = socket.getInputStream();
        this.outputStream = socket.getOutputStream();
        this.otherClient = otherClient;
        roundStartTime = System.nanoTime();

        while (true)
        {
            try
            {
                handleMessage(readMessage());
            }
            catch (IOException e)
            {
                otherClient.otherDissconnected = true;
                System.out.println("Client Disconnected attempting reconnect");
                tryReconnect(socket, reconnect);
                /*isAlive = false;

                try
                {
                    //*koolaid mans through your wall*
                    barrier.await(0, TimeUnit.NANOSECONDS);
                }
                catch (TimeoutException ignored)
                {
                    //tell other thread it may go as it pleases
                }*/
            }
        }
    }//todo CHECK RECONNECT PART WORK

    public static final long RECONNECT_GRACE_PERIOD_MS = 60*1000;//60s

    private void tryReconnect(Socket socket, ServerSocket serverSocket) throws IOException, BrokenBarrierException, InterruptedException
    {
        Socket reconnectedSocket = getReconnectedSocket(socket, serverSocket);

        if(reconnectedSocket == null)
        {
            isAlive = false;

            try
            {
                //*koolaid mans through your wall*
                barrier.await(0, TimeUnit.NANOSECONDS);
            }
            catch (TimeoutException ignored)
            {
                //tell other thread it may go as it pleases
            }
            throw new IOException("CLIENT NOT RECONNECT IN ACCEPTABLE TIME");//todo is propper?
        }

        System.out.println("Client Reconnected");


        this.socket = reconnectedSocket;
        this.inputStream = this.socket.getInputStream();
        this.outputStream = this.socket.getOutputStream();
    }

    private Socket getReconnectedSocket(Socket old, ServerSocket serverSocket) throws IOException
    {
        long start = System.currentTimeMillis();

        Socket newConnection;
        String oldIP = old.getInetAddress().getHostAddress();

        while ((System.currentTimeMillis() - start) < RECONNECT_GRACE_PERIOD_MS)
        {//todo potential little extra wait but ehhh
            long deltaTime = System.currentTimeMillis() - start;
            long timeout = RECONNECT_GRACE_PERIOD_MS - deltaTime;

            serverSocket.setSoTimeout((int) timeout);
            newConnection = serverSocket.accept();
            String newIP = newConnection.getInetAddress().getHostAddress();

            if(newIP.equals(oldIP))
            {
                return newConnection;
            }
        }

        return null;
    }

    private Message readMessage() throws IOException
    {
        return MessageFactory.getMessage(inputStream);
    }

    private void handleMessage(Message message) throws IOException, InterruptedException, BrokenBarrierException
    {
        Message response;

        switch (message.header.typeID)
        {
            case REVEAL_CELL_REQUEST ->
            {
                response = callHandler(
                        this::handleRevealCellRequest,
                        RevealCellRequest.class,
                        message);
            }
            case SELECT_BOARD_RESPONSE ->
            {
                response = callHandler(this::selectBoardResponseHandler,
                        SelectBoardResponse.class,
                        message);
            }
            case FLAG_CELL_REQUEST ->
            {
                response = callHandler(
                        this::handleFlagCellRequest,
                        FlagCellRequest.class,
                        message);
            }
            case UNACCEPTABLE ->
            {
                //We consider an unacceptable from the client as a time to nope out
                //that we way don't have the client and server going on a nuh uuuh battle
                throw new IllegalStateException("UNACCEPTABLE RECEIVED");
            }
            default ->
            {
                response = new Unacceptable();
            }
        }

        if(otherDissconnected == true)
        {
            new OtherClientDisconnected().writeFullMessageToStream(outputStream);
            otherDissconnected = false;
        }

        response.writeFullMessageToStream(outputStream);
    }

    @FunctionalInterface
    public interface Handler <T>
    {
        /**
         * @param message
         * @return Response
         * @throws IOException
         * @throws InterruptedException
         * @throws BrokenBarrierException
         */
        Message handle(T message) throws IOException, InterruptedException, BrokenBarrierException;
    }

    private <T extends Message> Message callHandler(Handler<T> handler, Class<T> clazz, Message message) throws IOException, InterruptedException, BrokenBarrierException
    {
        if(clazz.isInstance(message))
        {
            return handler.handle(clazz.cast(message));
        }
        else
        {
            throw new IllegalArgumentException("TypeID and class do not match");
        }
    }

    private SelectBoardAck selectBoardResponseHandler(SelectBoardResponse selectBoardResponse) throws BrokenBarrierException, InterruptedException
    {
        if(boardSelectState == BoardSelectState.NOT_SELECTING)
        {
            return new SelectBoardAck(SelectBoardAck.Code.NOT_YOUR_TURN);
        }

        if(selectBoardResponse.boardIndex >= boards.length || selectBoardResponse.boardIndex < 0)
        {
            return new SelectBoardAck(SelectBoardAck.Code.INVALID_BOARD_NUMBER);
        }

        otherClient.minesweeper.setBoard(boards[selectBoardResponse.boardIndex]);

        boardSelectState = BoardSelectState.NOT_SELECTING;

        barrier.await();

        generateNewBoard();

        return new SelectBoardAck(SelectBoardAck.Code.SUCCESS);
    }

    private FlagCellResponse handleFlagCellRequest(FlagCellRequest request) throws IOException
    {
        try
        {
            minesweeper.flagCell(request.x, request.y);

            if(minesweeper.getCell(request.x, request.y).isBomb())
            {
                lastFlaggedCorrectlyTime = System.nanoTime();
                flaggedBombCount++;
            }
        }
        catch (IndexOutOfBoundsException e)
        {
            return new FlagCellResponse(FlagCellResponse.Code.INVALID);
        }
        return new FlagCellResponse(FlagCellResponse.Code.SUCCESS);
    }

    private RevealCellResponse handleRevealCellRequest(RevealCellRequest revealCellRequest) throws IOException, InterruptedException, BrokenBarrierException
    {
        if(boardSelectState == BoardSelectState.SELECTING)
        {
            return new RevealCellResponse(RevealCellResponse.ReturnCode.ROUND_END,
                    new RoundEnd(RoundEnd.Type.SELECTING,
                            new SelectBoardRequest(BOARD_WIDTH,BOARD_HEIGHT, boards)));
        }

        try
        {
            lastRevealedTime = System.nanoTime();

            if(!minesweeper.getBoard()[revealCellRequest.x][revealCellRequest.y].isHidden())
            {
                return new RevealCellResponse(RevealCellResponse.ReturnCode.ALREADY_REVEALED_ERROR,
                        new GameState(
                                minesweeper.getWidth(),
                                minesweeper.getHeight(),
                                minesweeper.getBoard(),
                                otherClient.minesweeper.getBoard()));
            }

            minesweeper.revealCell(revealCellRequest.x, revealCellRequest.y);
        }
        catch (IndexOutOfBoundsException e)
        {
            return new RevealCellResponse(RevealCellResponse.ReturnCode.INVALID_CELL_ERROR,
                    null);
        }
        catch (GameWin e)
        {
            return handleRoundWin();
        }
        catch (GameLoss e)
        {
            this.isAlive = false;

            try
            {
                //*koolaid mans through your wall*
                barrier.await(0, TimeUnit.NANOSECONDS);
            }
            catch (TimeoutException ignored)
            {
                //tell other thread it may go as it pleases
            }//TODO CHECK ORDER OF THIS COOLAID MANING PREVIOUS AFTER RESPONSE
            catch (BrokenBarrierException broken)
            {
                //todo what here
            }

            if(otherClient.isAlive == false)
            {
                return new RevealCellResponse(RevealCellResponse.ReturnCode.GAME_END,
                        new GameEnd(GameEnd.Type.WIN));
            }
            else
            {
                return new RevealCellResponse(RevealCellResponse.ReturnCode.GAME_END,
                        new GameEnd(GameEnd.Type.LOSS));
            }
        }

        return new RevealCellResponse(RevealCellResponse.ReturnCode.GAME_STATE_RETURN,
                    new GameState(
                            minesweeper.getWidth(),
                            minesweeper.getHeight(),
                            minesweeper.getBoard(),
                            otherClient.minesweeper.getBoard()));//todo ACTUALLY RETURN OTHER BOARD
    }

    private RevealCellResponse handleRoundWin() throws IOException, InterruptedException, BrokenBarrierException
    {
        lastRoundTime = System.nanoTime() - roundStartTime;
        totalRoundTime += lastRoundTime;
        roundsComplete += 1;

        try
        {
            barrier.await();
        }
        catch (BrokenBarrierException e)
        {
            return new RevealCellResponse(RevealCellResponse.ReturnCode.GAME_END,
                    new GameEnd(GameEnd.Type.WIN));
        }


        if(roundsComplete < MAX_ROUNDS)
        {
            if(otherClient.lastRoundTime < lastRoundTime)
            {
                boardSelectState = BoardSelectState.SELECTING;
                return getBoardOptionsRequest();//handelBoardSelect();
            }
            else if(otherClient.lastRoundTime == lastRoundTime &&
                    System.identityHashCode(this) > System.identityHashCode(otherClient))
            {//Object hashcode gaunted to be different, so who ever has the higher hashcode gets to select
                boardSelectState = BoardSelectState.SELECTING;
                return getBoardOptionsRequest();//handelBoardSelect();
            }
            else
            {
                barrier.await();
                return new RevealCellResponse(RevealCellResponse.ReturnCode.ROUND_END,
                        new RoundEnd(RoundEnd.Type.WAITING, null));
            }
        }
        else
        {
            barrier.await();
            return decideWinner();
        }
    }

    private RevealCellResponse decideWinner()
    {
        if(otherClient.totalRoundTime < totalRoundTime)
        {
            return new RevealCellResponse(RevealCellResponse.ReturnCode.GAME_END,
                    new GameEnd(GameEnd.Type.LOSS));
        }
        else if (otherClient.totalRoundTime == totalRoundTime)
        {//TODO EXPAND CASE
            return new RevealCellResponse(RevealCellResponse.ReturnCode.GAME_END,
                    new GameEnd(GameEnd.Type.DRAW));
        }
        else
        {
            return new RevealCellResponse(RevealCellResponse.ReturnCode.GAME_END,
                    new GameEnd(GameEnd.Type.WIN));
        }
    }

    enum BoardSelectState
    {
        NOT_SELECTING,
        SELECTING
    }

    BoardSelectState boardSelectState = BoardSelectState.NOT_SELECTING;
    CellByte[][][] boards = null;

    public void generateNewBoard()
    {
        minesweeper.setBoard(Minesweeper.createBoardFromSeed(BOARD_WIDTH,BOARD_HEIGHT,BOARD_BOMBS, random.nextLong()));
    }

    private RevealCellResponse getBoardOptionsRequest()
    {
        //minesweeper.setBoard(Minesweeper.createBoardFromSeed(BOARD_WIDTH,BOARD_HEIGHT,BOARD_BOMBS, random.nextLong()));//NEED A NEW BOARD FOR YOUR GAME

        boards = new CellByte[][][]
                {
                        Minesweeper.createBoardFromSeed(BOARD_WIDTH,BOARD_HEIGHT,BOARD_BOMBS, random.nextLong()),
                        Minesweeper.createBoardFromSeed(BOARD_WIDTH,BOARD_HEIGHT,BOARD_BOMBS, random.nextLong()),
                        Minesweeper.createBoardFromSeed(BOARD_WIDTH,BOARD_HEIGHT,BOARD_BOMBS, random.nextLong())
                };

        return new RevealCellResponse(RevealCellResponse.ReturnCode.ROUND_END,
                new RoundEnd(RoundEnd.Type.SELECTING,
                        new SelectBoardRequest(BOARD_WIDTH,BOARD_HEIGHT, boards)));
    }
}
